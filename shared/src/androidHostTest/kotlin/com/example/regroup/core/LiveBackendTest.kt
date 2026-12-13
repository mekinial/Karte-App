package com.example.regroup.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.setMain
import java.util.concurrent.Executors
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Two "phones" (two guest accounts) drive one convoy through the real backend.
 * Talks to the internet, so it runs only when asked: set REGROUP_LIVE_TEST=1.
 */
class LiveBackendTest {
    private val path = SampleMeets.sundayRunPath

    @Test
    fun twoPhonesShareOneConvoy() = runBlocking {
        assumeTrue("Set REGROUP_LIVE_TEST=1 to run against the backend", System.getenv("REGROUP_LIVE_TEST") == "1")
        // Nothing here should need the main thread, which a plain JVM test lacks; just in case.
        Dispatchers.setMain(Executors.newSingleThreadExecutor().asCoroutineDispatcher())
        // A stuck step fails the test (and still deletes the test accounts) instead of hanging the build.
        withTimeout(5.minutes) { twoPhones() }
    }

    private suspend fun twoPhones() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val clock = { Clock.System.now().toEpochMilliseconds() }
        val stamp = clock()

        val leader = Cloud.create(rememberSignIn = false, followAppLifecycle = false)
        val follower = Cloud.create(rememberSignIn = false, followAppLifecycle = false)
        val outsider = Cloud.create(rememberSignIn = false, followAppLifecycle = false)
        try {
            leader.signIn(); follower.signIn(); outsider.signIn()
            leader.saveProfile(Profile("Test leader $stamp", "Civic"))
            follower.saveProfile(Profile("Test follower", "GR86"))
            outsider.saveProfile(Profile("Test outsider", "Golf"))
            val id = "zz-live-test-$stamp"
            val draft = SampleMeets.sundayRun(stamp + 30 * 60_000).copy(id = id, title = "Live test", maxCars = 2)
            leader.createMeet(draft)

            // Invite link only: nobody else sees the meet or can answer it without the link's token.
            val token = leader.meetLinkToken(id)
            val wrong = "0".repeat(64)
            assertTrue(follower.meets(stamp).none { it.id == id }, "someone else's meet isn't in your list")
            assertNull(follower.meet(id), "nor can it be read by id")
            assertNull(follower.visibleProfileName(leader.userId!!), "nor its organiser's name and car")
            assertTrue(runCatching { follower.rsvp(id, RsvpStatus.GOING, "GR86") }.isFailure, "no answer without the token")
            assertTrue(runCatching { follower.rsvp(id, RsvpStatus.GOING, "GR86", wrong) }.isFailure, "nor with a wrong one")
            assertNull(follower.meetByLink(id, wrong), "a wrong token opens nothing")
            assertTrue(runCatching { follower.meetLinkToken(id) }.isFailure, "only the organiser gets the token")
            val opened = follower.meetByLink(id, token)
            assertEquals("Live test", opened?.title, "the invite link opens the meet")
            assertEquals("Test leader $stamp", opened?.organiser)
            assertEquals<List<String>?>(listOf(leader.userId!!), opened?.going?.map { it.userId }, "with who's going")
            assertTrue(follower.meets(stamp).none { it.id == id }, "opening the link alone doesn't add it to the list")

            assertTrue(follower.rsvp(id, RsvpStatus.GOING, "GR86", token))
            assertTrue(follower.meets(stamp).any { it.id == id }, "answering keeps the meet in your list")
            assertEquals("Test leader $stamp", follower.visibleProfileName(leader.userId!!), "drivers in a meet see each other")
            assertFalse(outsider.rsvp(id, RsvpStatus.GOING, "Golf", token), "a full meet refuses a third car")
            assertTrue(outsider.meets(stamp).none { it.id == id }, "a refused answer grants nothing")

            val meet = leader.meets(stamp).first { it.id == id }
            assertEquals(2, meet.going.size)
            assertEquals(leader.userId, meet.organiserId)

            val convoyId = leader.startConvoy(id)
            assertEquals(convoyId, follower.startConvoy(id), "the second driver joins the same convoy")

            val followerChannel = follower.joinConvoy(convoyId)
            val leaderChannel = leader.joinConvoy(convoyId)
            val a = LiveConvoy(convoyId, meet, leaderChannel, scope, clock, myCarId = leader.userId,
                myName = "Leader", leaderCarId = meet.organiserId, startPhase = ConvoyPhase.GATHERING,
                endInBackend = { leader.endConvoy(convoyId) }, isEndedInBackend = { leader.convoyEnded(convoyId) })
            val b = LiveConvoy(convoyId, meet, followerChannel, scope, clock, myCarId = follower.userId,
                myName = "Follower", leaderCarId = meet.organiserId, startPhase = ConvoyPhase.GATHERING,
                endInBackend = { follower.endConvoy(convoyId) }, isEndedInBackend = { follower.convoyEnded(convoyId) })
            a.start(); b.start()
            delay(500)

            // Both arrive at the meeting point: each phone counts both and sets off by itself.
            a.updateMyPosition(path[0]); b.updateMyPosition(path[0])
            waitFor { a.state.value.phase == ConvoyPhase.DRIVING && b.state.value.phase == ConvoyPhase.DRIVING }
            assertEquals(2, b.state.value.checkedInIds.size)

            // The leader drives far ahead: the follower's phone sees the split.
            a.updateMyPosition(path[path.size / 2]); b.updateMyPosition(path[1])
            waitFor { !b.state.value.isTogether }
            assertTrue(follower.userId in b.state.value.cutOffIds)
            assertTrue(a.state.value.leaderPrompt != null)

            b.sendQuickCall("Pulled over")
            waitFor { a.state.value.messages.any { it.endsWith("Pulled over") } }

            // A driver who isn't the organiser sends a fake "end": nobody believes it.
            followerChannel.send(convoyId, ConvoyMessage("Follower", "Ended the convoy", clock(), ConvoyMessage.END))
            delay(3_000)
            assertFalse(a.state.value.isEnded, "a fake end from another driver is ignored")
            assertFalse(b.state.value.isEnded)

            // The outsider reads the meet's answers and convoys directly: nothing comes back.
            assertTrue(outsider.visibleAnswerers(id).isEmpty(), "answers are hidden from outsiders")
            assertEquals(0, outsider.visibleConvoyCount(id), "convoys are hidden from outsiders")
            assertEquals(2, follower.visibleAnswerers(id).size, "drivers in the meet see its answers")
            assertEquals(1, follower.visibleConvoyCount(id))

            // The outsider tries the convoy's private channel: whatever happens, nothing they send arrives.
            // Longer than joinConvoy's own 30 s limit, so a refused join ends there (and is cleaned up) first.
            val intruder = withTimeoutOrNull(45_000) { runCatching { outsider.joinConvoy(convoyId) }.getOrNull() }
            assertNull(intruder, "an outsider isn't let into the convoy's channel")
            runCatching { intruder?.send(convoyId, ConvoyMessage("Outsider", "Intruder here", clock(), ConvoyMessage.CHAT)) }
            delay(3_000)
            assertTrue(a.state.value.messages.none { it.endsWith("Intruder here") }, "an outsider can't talk to the convoy")
            runCatching { intruder?.leave() }

            // Only the organiser can end the drive in the backend.
            follower.endConvoy(convoyId)
            assertFalse(follower.convoyEnded(convoyId), "a driver who isn't the organiser can't end it")

            // Each phone records its own drive; someone not going can't.
            leader.recordAttendance(convoyId, arrived = false)
            follower.recordAttendance(convoyId, arrived = true)
            follower.recordAttendance(convoyId, arrived = false) // a late "came" doesn't undo arriving
            assertTrue(runCatching { outsider.recordAttendance(convoyId, arrived = true) }.isFailure)

            // The leader ends it for everyone.
            a.end()
            waitFor { b.state.value.isEnded }

            // The organiser's past drives (asked as if two hours on, when the meet has started).
            val past = leader.pastDrives(stamp + 2 * 3_600_000).first { it.meetId == id }
            assertEquals("2 of 2 came", past.headline)
            assertEquals(listOf("Test follower"), past.came.filter { it.arrived }.map { it.name })
            assertTrue(follower.pastDrives(stamp + 2 * 3_600_000).none { it.meetId == id }, "only the organiser sees it")

            // Invite past drivers. The follower came on the leader's drive; the outsider didn't.
            val answered = "zz-live-test-answered-$stamp"
            val next = "zz-live-test-next-$stamp"
            val outsiders = "zz-live-test-outsider-$stamp"
            leader.createMeet(draft.copy(id = answered, title = "Live test, answered"))
            leader.createMeet(draft.copy(id = next, title = "Live test, next"))
            outsider.createMeet(draft.copy(id = outsiders, title = "Live test, outsider's"))
            assertTrue(runCatching { follower.invitePastDrivers(next) }.isFailure, "only the organiser can invite")
            // One meet's token opens no other meet.
            assertNull(follower.meetByLink(answered, token), "meet A's token doesn't open meet B")
            assertTrue(runCatching { follower.rsvp(answered, RsvpStatus.MAYBE, "GR86", token) }.isFailure, "nor answers it")
            // A driver who came and has already answered isn't invited.
            assertTrue(follower.rsvp(answered, RsvpStatus.MAYBE, "GR86", leader.meetLinkToken(answered)))
            assertEquals(0, leader.invitePastDrivers(answered), "the follower already answered")
            assertTrue(follower.myInvites()[answered] == null)
            assertEquals(1, leader.invitePastDrivers(next), "the follower came; the organiser and the outsider aren't invited")
            assertEquals(0, leader.invitePastDrivers(next), "nobody is invited twice")
            assertEquals(-1, outsider.invitePastDrivers(outsiders), "nobody has come on the outsider's drives")
            assertEquals("Test leader $stamp", follower.myInvites()[next])
            // Privacy: someone else reading the meet's invites with no user filter sees nothing.
            assertTrue(outsider.invitedTo(next).isEmpty(), "invites are private to the invited driver and the organiser")
            assertTrue(outsider.myInvites().isEmpty())
            assertEquals(listOf(follower.userId), leader.invitedTo(next), "the organiser sees who they invited")
            val seen = Invites.applyTo(follower.meets(stamp), follower.myInvites()).first { it.id == next }
            assertEquals("Invited by Test leader $stamp", Invites.label(seen, answered = false))
            assertTrue(outsider.meets(stamp).none { it.id == next }, "an invite shows the meet only to the invited driver")
            assertTrue(follower.rsvp(next, RsvpStatus.MAYBE, "GR86"), "an invited driver answers without a token")
            assertEquals(0, leader.invitePastDrivers(next))

            // Make a new invite link: the old one stops working for anyone new; who already answered keeps the meet.
            val oldLink = leader.meetLinkToken(answered)
            assertTrue(runCatching { follower.newMeetLink(answered) }.isFailure, "only the organiser makes a new link")
            assertTrue(runCatching { outsider.newMeetLink(answered) }.isFailure)
            assertEquals(oldLink, leader.meetLinkToken(answered), "a refused attempt changes nothing")
            val newLink = leader.newMeetLink(answered)
            assertTrue(MeetLinks.isToken(newLink), "64 hex characters, like the first")
            assertTrue(newLink != oldLink)
            assertEquals(newLink, leader.meetLinkToken(answered), "Invite and the QR code get the new link")
            assertNull(outsider.meetByLink(answered, oldLink), "the old link opens nothing")
            assertTrue(runCatching { outsider.rsvp(answered, RsvpStatus.MAYBE, "Golf", oldLink) }.isFailure, "nor answers it")
            assertTrue(follower.meets(stamp).any { it.id == answered }, "a driver who answered keeps the meet")
            assertTrue(follower.rsvp(answered, RsvpStatus.NOT_GOING, "GR86"), "and can still change their answer")
            assertEquals(2, follower.visibleAnswerers(answered).size, "and still sees the answers")
            assertEquals("Live test, answered", outsider.meetByLink(answered, newLink)?.title, "the new link works")
            assertTrue(outsider.rsvp(answered, RsvpStatus.MAYBE, "Golf", newLink), "and lets a new driver answer")
            // An invited driver who hasn't answered keeps the meet through a new link too (the invite, not the token).
            val invitedOnly = "zz-live-test-invited-$stamp"
            leader.createMeet(draft.copy(id = invitedOnly, title = "Live test, invited"))
            assertEquals(1, leader.invitePastDrivers(invitedOnly), "the follower came before, so is invited")
            assertTrue(follower.visibleAnswerers(invitedOnly).none { it == follower.userId }, "and hasn't answered")
            leader.newMeetLink(invitedOnly)
            assertTrue(follower.meets(stamp).any { it.id == invitedOnly }, "an invited driver keeps the meet after a new link")
            assertTrue(follower.rsvp(invitedOnly, RsvpStatus.MAYBE, "GR86"), "and can still answer without any token")

            // Live updates arrive on the follower's own private channel (meet-changes:<uid>), and nobody else can join it.
            val followerUpdates = Cloud.changesChannel(Cloud.MEET_CHANGES, follower.userId)
            assertTrue(follower.canJoinChangesChannel(followerUpdates, 15.seconds), "you can join your own updates channel")
            // Each refusal is checked between two joins the outsider is allowed, on the same socket, so a
            // "can't join" can't come from a socket that was stuck or down at the time.
            val outsiderOwn = Cloud.changesChannel(Cloud.MEET_CHANGES, outsider.userId)
            assertTrue(outsider.canJoinChangesChannel(outsiderOwn, 40.seconds), "the outsider's socket works")
            assertFalse(outsider.canJoinChangesChannel(followerUpdates, 10.seconds), "another account can't join it")
            assertTrue(outsider.canJoinChangesChannel(outsiderOwn, 40.seconds), "the socket still works after a refusal")
            assertFalse(
                outsider.canJoinChangesChannel(Cloud.changesChannel(Cloud.INVITE_CHANGES, follower.userId), 10.seconds),
                "nor someone else's invite updates",
            )
            assertTrue(outsider.canJoinChangesChannel(outsiderOwn, 40.seconds), "and after the second")
            val heard = java.util.concurrent.atomic.AtomicInteger(0)
            val joined = CompletableDeferred<Unit>()
            val listening = scope.launch { follower.meetChanges(onJoined = { joined.complete(Unit) }).collect { heard.incrementAndGet() } }
            withTimeout(15.seconds) { joined.await() }
            leader.updateMeet(leader.meet(answered)!!.copy(notes = "Changed by the live test"))
            waitFor { heard.get() > 0 }
            listening.cancel()
            leader.deleteMeet(invitedOnly)
            leader.deleteMeet(answered)
            leader.deleteMeet(next)
            outsider.deleteMeet(outsiders)

            a.stop(); b.stop()
            leaderChannel.leave(); followerChannel.leave()
            leader.deleteMeet(id)
            assertTrue(leader.meets(stamp).none { it.id == id }, "the test meet is cleaned up")
        } finally {
            // The test drivers delete their own accounts (and the meet with them), even when a check fails
            // or the test runs out of time.
            withContext(NonCancellable) {
                withTimeoutOrNull(30_000) {
                    runCatching { follower.deleteMyAccount() }
                    runCatching { outsider.deleteMyAccount() }
                    runCatching { leader.deleteMyAccount() }
                }
            }
            scope.cancel()
        }
    }

    private suspend fun waitFor(check: () -> Boolean) = withTimeout(15_000) {
        while (!check()) delay(200)
    }
}
