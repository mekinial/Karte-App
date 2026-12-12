package com.example.regroup.core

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

    @Test
    fun sharedMeetIdsSayNothingAboutTheMeet() {
        val id = sharedMeetId(Random(1))
        assertTrue(Regex("^m-[a-z0-9]{16}$").matches(id))
        assertTrue(Regex("^[a-z0-9-]{1,80}$").matches(id), "fits the backend's id rule")
        assertNotEquals(id, sharedMeetId(Random(2)))
    }
}
