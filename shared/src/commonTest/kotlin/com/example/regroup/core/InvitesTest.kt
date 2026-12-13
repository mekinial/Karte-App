package com.example.regroup.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InvitesTest {
    private val now = 1_800_000_000_000L
    private val meet = SampleMeets.sundayRun(now + 86_400_000L).copy(demo = false, id = "sunday-run-ab12")

    @Test
    fun resultSaysHowManyWereInvited() {
        assertEquals("Invited 6 drivers", Invites.resultText(6))
        assertEquals("Invited 1 driver", Invites.resultText(1))
        assertEquals("Everyone who came before is already invited", Invites.resultText(0))
        assertEquals("Nobody has come on your drives yet", Invites.resultText(-1))
    }

    @Test
    fun errorIsPlain() {
        assertEquals("Couldn't invite drivers: no connection", Invites.errorText("no connection"))
        fun backend(message: String) = RuntimeException("{\"code\":\"P0001\",\"message\":\"$message\",\"details\":null}\nURL: https://example.invalid/rest/v1/rpc/invite_past_drivers")
        assertEquals("Only the organiser can invite drivers to this meet", plain(backend("Only the organiser can invite drivers to this meet")))
        assertEquals("This meet no longer exists", plain(backend("This meet no longer exists")))
        assertEquals("Sign in first", plain(backend("Sign in first")))
        assertEquals("You can invite up to 500 drivers a day", plain(backend("You can invite up to 500 drivers a day")))
        assertEquals("You can only invite drivers to a meet that hasn't started", plain(backend("You can only invite drivers to a meet that hasn't started")))
        assertEquals("no connection", plain(io.github.jan.supabase.auth.exception.TokenExpiredException()), "the sign-in ran out offline")
    }

    @Test
    fun labelShowsUntilYouAnswer() {
        val invited = meet.copy(invitedBy = "Aisha")
        assertEquals("Invited by Aisha", Invites.label(invited, answered = false))
        assertNull(Invites.label(invited, answered = true))
        assertNull(Invites.label(meet, answered = false))
        assertNull(Invites.label(meet.copy(invitedBy = " "), answered = false))
    }

    @Test
    fun invitesAreMatchedToTheirMeets() {
        val other = meet.copy(id = "night-drive-cd34")
        val marked = Invites.applyTo(listOf(meet, other), mapOf("night-drive-cd34" to "Ben", "gone-meet" to "Chen"))
        assertNull(marked[0].invitedBy)
        assertEquals("Ben", marked[1].invitedBy)
        assertEquals(2, marked.size)
    }

    @Test
    fun onlyTheOrganiserInvitesToASharedUpcomingMeet() {
        assertTrue(Invites.canInvite(meet, isMine = true, online = true, nowEpochMs = now))
        assertFalse(Invites.canInvite(meet, isMine = false, online = true, nowEpochMs = now))
        assertFalse(Invites.canInvite(meet, isMine = true, online = false, nowEpochMs = now))
        assertFalse(Invites.canInvite(meet.copy(demo = true), isMine = true, online = true, nowEpochMs = now))
        assertFalse(Invites.canInvite(meet, isMine = true, online = true, nowEpochMs = meet.startsAtEpochMs))
    }

    @Test
    fun storeHidesTheLabelOnceYouAnswer() {
        // Practice meets match answers by name; the store has no backend in tests.
        val invited = SampleMeets.sundayRun(now).copy(id = "invited-practice", invitedBy = "Aisha", rsvps = emptyList())
        assertEquals("Invited by Aisha", MeetStore.invitedLabel(invited))
        val answered = invited.withRsvp(Rsvp(MeetStore.myName(), "", RsvpStatus.MAYBE))
        assertNull(MeetStore.invitedLabel(answered))
    }
}
