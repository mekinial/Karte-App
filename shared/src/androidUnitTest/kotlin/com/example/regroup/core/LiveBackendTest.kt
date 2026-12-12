package com.example.regroup.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.setMain
import java.util.concurrent.Executors
import kotlinx.datetime.Clock
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
        // The sign-in library watches the app's lifecycle on the main thread, which a plain JVM test lacks.
        Dispatchers.setMain(Executors.newSingleThreadExecutor().asCoroutineDispatcher())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val clock = { Clock.System.now().toEpochMilliseconds() }
        val stamp = clock()

        val leader = Cloud.create(rememberSignIn = false)
        val follower = Cloud.create(rememberSignIn = false)
        val outsider = Cloud.create(rememberSignIn = false)
        leader.signIn(); follower.signIn(); outsider.signIn()
        leader.saveProfile(Profile("Test leader $stamp", "Civic"))
        follower.saveProfile(Profile("Test follower", "GR86"))
        outsider.saveProfile(Profile("Test outsider", "Golf"))
        try {
            val id = "zz-live-test-$stamp"
            val draft = SampleMeets.sundayRun(stamp + 30 * 60_000).copy(id = id, title = "Live test", maxCars = 2)
            leader.createMeet(draft)
            assertTrue(follower.rsvp(id, RsvpStatus.GOING, "GR86"))
            assertFalse(outsider.rsvp(id, RsvpStatus.GOING, "Golf"), "a full meet refuses a third car")

            val meet = leader.meets(stamp).first { it.id == id }
            assertEquals(2, meet.going.size)
            assertEquals(leader.userId, meet.organiserId)

            val convoyId = leader.startConvoy(id)
            assertEquals(convoyId, follower.startConvoy(id), "the second driver joins the same convoy")

            val followerChannel = follower.joinConvoy(convoyId)
            val a = LiveConvoy(convoyId, meet, leader.joinConvoy(convoyId), scope, clock, myCarId = leader.userId,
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
            // A driver who came and has already answered isn't invited.
            assertTrue(follower.rsvp(answered, RsvpStatus.MAYBE, "GR86"))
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
            assertTrue(follower.rsvp(next, RsvpStatus.MAYBE, "GR86"))
            assertEquals(0, leader.invitePastDrivers(next))
            leader.deleteMeet(answered)
            leader.deleteMeet(next)
            outsider.deleteMeet(outsiders)

            a.stop(); b.stop()
            leader.deleteMeet(id)
            assertTrue(leader.meets(stamp).none { it.id == id }, "the test meet is cleaned up")
        } finally {
            // The test drivers delete their own accounts (and the meet with them), even when a check fails.
            runCatching { follower.deleteMyAccount() }
            runCatching { outsider.deleteMyAccount() }
            runCatching { leader.deleteMyAccount() }
            scope.cancel()
        }
    }

    private suspend fun waitFor(check: () -> Boolean) = withTimeout(15_000) {
        while (!check()) delay(200)
    }
}
