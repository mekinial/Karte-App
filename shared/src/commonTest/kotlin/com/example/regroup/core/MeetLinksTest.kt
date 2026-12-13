package com.example.regroup.core

import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MeetLinksTest {
    private val token = "0123456789abcdef".repeat(4)

    @Test
    fun linksCarryTheTokenWhenThereIsOne() {
        assertEquals("karte://meet/m-abc?t=$token", MeetLinks.build("m-abc", token))
        assertEquals("karte://meet/m-abc", MeetLinks.build("m-abc", null))
        assertEquals("karte://meet/m-abc", MeetLinks.build("m-abc", ""))
    }

    @Test
    fun aBuiltLinkReadsBack() {
        assertEquals(MeetLink("m-abc", token), MeetLinks.parse(MeetLinks.build("m-abc", token)))
        assertEquals(MeetLink("sunday-run", null), MeetLinks.parse(MeetLinks.build("sunday-run", null)))
    }

    @Test
    fun oldLinksAndOddShapesStillRead() {
        // Links shared before tokens: the meet, no token (the app then says the link has expired).
        assertEquals(MeetLink("coffee-run-ab3x", null), MeetLinks.parse("karte://meet/coffee-run-ab3x"))
        assertEquals(MeetLink("m-abc", null), MeetLinks.parse("karte://meet/m-abc/"))
        assertEquals(MeetLink("m-abc", token), MeetLinks.parse("  karte://meet/m-abc?utm=x&t=$token#top "))
        assertEquals(MeetLink("m-abc", null), MeetLinks.parse("karte://meet/m-abc?t="))
        assertEquals(MeetLink("m-abc", "wrong!"), MeetLinks.parse("karte://meet/m-abc?t=wrong!"), "the backend judges the token")
    }

    @Test
    fun otherLinksAreNotMeetLinks() {
        assertNull(MeetLinks.parse("https://example.com/meet/m-abc"))
        assertNull(MeetLinks.parse("karte://convoy/123"))
        assertNull(MeetLinks.parse("karte://meet/"))
        assertNull(MeetLinks.parse("karte://meet/Has Spaces"))
        assertNull(MeetLinks.parse("karte://meet/../secret"))
        assertNull(MeetLinks.parse("karte://meet/" + "a".repeat(81)))
    }

    @Test
    fun theOrganiserSharesTheTokenAndTheCalendarDoesNot() {
        val meet = SampleMeets.sundayRun(0).copy(id = "m-abc", demo = false, linkToken = token)
        assertEquals("karte://meet/m-abc?t=$token", meet.inviteLink)
        assertTrue(meet.canShareInvite)
        assertFalse(token in meet.calendarNotes, "a shared calendar mustn't hand out the invite")
        assertTrue("karte://meet/m-abc" in meet.calendarNotes)
        assertFalse(meet.copy(linkToken = null).canShareInvite, "a driver who isn't the organiser has no link to share")
        assertTrue(SampleMeets.sundayRun(0).canShareInvite, "practice meets can still be shown off")
    }

    @Test
    fun theWordsForAMissingMeet() {
        assertEquals(
            "This invite link has expired or is wrong. Ask the organiser for a new one.",
            MeetLinks.missingText(LinkStatus.BAD, online = true),
        )
        assertEquals(MeetLinks.BAD_LINK, MeetLinks.missingText(LinkStatus.BAD, online = false))
        assertEquals("Loading this meet…", MeetLinks.missingText(LinkStatus.CHECKING, online = true))
        assertEquals(MeetLinks.LOADING, MeetLinks.missingText(null, online = false))
        assertEquals("This meet isn't listed. It may have been cancelled.", MeetLinks.missingText(null, online = true))
        assertEquals(
            "Couldn't check this invite link. Check your connection and try again.",
            MeetLinks.missingText(LinkStatus.FAILED, online = true),
        )
    }

    @Test
    fun tryAgainOnlyWhenItCanHelp() {
        assertTrue(MeetLinks.canRetry(LinkStatus.FAILED, online = false), "a failed check can be retried, token and all")
        assertTrue(MeetLinks.canRetry(null, online = true))
        assertFalse(MeetLinks.canRetry(null, online = false))
        assertFalse(MeetLinks.canRetry(LinkStatus.CHECKING, online = true))
        assertFalse(MeetLinks.canRetry(LinkStatus.BAD, online = true), "a wrong link needs a new one from the organiser")
    }

    @Test
    fun theBackendsRefusalReadsPlainly() {
        val e = RuntimeException(
            """{"code":"P0001","message":"This invite link has expired or is wrong. Ask the organiser for a new one."}""",
        )
        assertEquals(MeetLinks.BAD_LINK, plain(e))
    }

    @Test
    fun theEmptyListSaysHowMeetsArrive() {
        assertTrue("invite link" in MeetLinks.EMPTY_TEXT)
        assertTrue("New meet" in MeetLinks.EMPTY_TEXT)
    }

    private fun storedMeet(title: String): Meet {
        MeetStore.load(0)
        val draft = MeetDraft(title, 10_000, Place("Start", LatLng(1.30, 103.80)), Place("End", LatLng(1.40, 103.90)), emptyList(), 8, "")
        return MeetStore.create(draft, MeetStore.myName(), "My car", nowEpochMs = 0)!!
    }

    @Test
    fun aNewLinkReplacesTheOldOneForInviteAndTheQrCode() = runTest {
        val meet = storedMeet("New link test")
        val fresh = "fedcba9876543210".repeat(4)
        var asked: String? = null
        val words = MeetStore.replaceLinkToken(meet.id) { id -> asked = id; fresh }
        assertEquals(meet.id, asked, "the backend is asked for this meet's new link")
        assertEquals(MeetLinks.NEW_LINK_DONE, words)
        val now = MeetStore.meet(meet.id)!!
        assertEquals(fresh, now.linkToken)
        assertEquals("karte://meet/${meet.id}?t=$fresh", now.inviteLink, "Invite and the QR code share the new link")

        // A second new link replaces the first in turn.
        MeetStore.replaceLinkToken(meet.id) { token }
        assertEquals(MeetLinks.build(meet.id, token), MeetStore.meet(meet.id)!!.inviteLink)
        MeetStore.cancel(meet.id)
    }

    @Test
    fun aFailedNewLinkKeepsTheOldOne() = runTest {
        val meet = storedMeet("Failed link test")
        MeetStore.replaceLinkToken(meet.id) { token }
        val refused = MeetStore.replaceLinkToken(meet.id) {
            throw RuntimeException("""{"code":"P0001","message":"Only the organiser can make a new invite link"}""")
        }
        assertEquals("Couldn't make a new link: Only the organiser can make a new invite link", refused)
        assertEquals(token, MeetStore.meet(meet.id)!!.linkToken, "the old link still works")
        val odd = MeetStore.replaceLinkToken(meet.id) { "not-a-token" }
        assertTrue(odd.startsWith("Couldn't make a new link: "))
        assertEquals(token, MeetStore.meet(meet.id)!!.linkToken, "an odd answer isn't shared")
        MeetStore.cancel(meet.id)
    }

    @Test
    fun onlyTheOrganiserOfASharedMeetMakesANewLink() {
        val shared = SampleMeets.sundayRun(0).copy(id = "m-abc", demo = false, linkToken = token)
        assertTrue(MeetLinks.canMakeNew(shared, isMine = true, online = true))
        assertFalse(MeetLinks.canMakeNew(shared, isMine = false, online = true), "only the organiser")
        assertFalse(MeetLinks.canMakeNew(shared, isMine = true, online = false), "not offline")
        assertFalse(MeetLinks.canMakeNew(shared.copy(linkToken = null), isMine = true, online = true), "not before the link has loaded")
        assertFalse(MeetLinks.canMakeNew(SampleMeets.sundayRun(0), isMine = true, online = true), "practice meets have no real link")
        val offline = storedMeet("Offline link test")
        assertFalse(MeetStore.canMakeNewLink(offline), "a meet made offline is a practice meet")
        MeetStore.cancel(offline.id)
    }

    @Test
    fun theNewLinkWords() {
        assertEquals("Make a new invite link", MeetLinks.NEW_LINK)
        assertEquals("Make a new link?", MeetLinks.NEW_LINK_CONFIRM_TITLE)
        assertEquals("The old link stops working for anyone who hasn't answered or been invited.", MeetLinks.NEW_LINK_CONFIRM_TEXT)
        assertEquals("Make new link", MeetLinks.NEW_LINK_CONFIRM)
        assertEquals("Cancel", MeetLinks.NEW_LINK_CANCEL)
        assertTrue(MeetLinks.isToken(token))
        assertFalse(MeetLinks.isToken(token.uppercase()))
        assertFalse(MeetLinks.isToken(token.drop(1)))
    }

    @Test
    fun meetUpdatesUseAPrivateChannelOfYourOwn() {
        assertEquals("meet-changes:abc-123", Cloud.changesChannel(Cloud.MEET_CHANGES, "abc-123"))
        assertEquals("invite-changes:abc-123", Cloud.changesChannel(Cloud.INVITE_CHANGES, "abc-123"))
        assertTrue(runCatching { Cloud.changesChannel(Cloud.MEET_CHANGES, null) }.isFailure, "not before signing in")
        assertTrue(runCatching { Cloud.changesChannel(Cloud.MEET_CHANGES, "") }.isFailure)
    }

    @Test
    fun sharedMeetIdsSayNothingAboutTheMeet() {
        val id = sharedMeetId(Random(1))
        assertTrue(Regex("^m-[a-z0-9]{16}$").matches(id))
        assertTrue(Regex("^[a-z0-9-]{1,80}$").matches(id), "fits the backend's id rule")
        assertNotEquals(id, sharedMeetId(Random(2)))
    }
}
