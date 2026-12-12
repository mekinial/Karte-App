package com.example.regroup.core

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UxFixesTest {
    private val route = Route(listOf(LatLng(1.30, 103.80), LatLng(1.30, 103.83)))
    private fun convoy(me: String?, leader: String?) = ConvoyState(
        route, listOf(Car("a", "Aisha (leader)", 0.0, 0.0), Car("b", "Bo", 0.0, 0.0)), 600.0,
        myCarId = me, leaderCarId = leader,
    )

    @Test
    fun theOrganiserIsAskedToEndForEveryoneAndEveryoneElseToLeave() {
        val leader = EndConvoyText.forState(convoy(me = "a", leader = "a"), practice = false)
        assertEquals("End convoy", leader.button)
        assertEquals("End the convoy for everyone?", leader.title)
        assertEquals("End for everyone", leader.confirm)
        assertEquals("Keep driving", leader.cancel)
        assertTrue(leader.forEveryone)

        val driver = EndConvoyText.forState(convoy(me = "b", leader = "a"), practice = false)
        assertEquals("Leave convoy", driver.button)
        assertEquals("Leave the convoy?", driver.title)
        assertEquals("Leave", driver.confirm)
        assertEquals("Stay", driver.cancel)
        assertFalse(driver.forEveryone)

        // A watcher (no car) and a convoy without a known leader only ever leave.
        assertEquals(EndConvoyText.LEAVE, EndConvoyText.forState(convoy(me = null, leader = "a"), practice = false))
        assertEquals(EndConvoyText.LEAVE, EndConvoyText.forState(convoy(me = null, leader = null), practice = false))
    }

    @Test
    fun theNotificationButtonFollowsTheRole() {
        assertEquals("Leave convoy", LocationNotice.text(LocationUse.SHARING, "Run", "", EndConvoyText.LEAVE.button).action)
        assertEquals("End convoy", LocationNotice.text(LocationUse.SHARING, "Run", "").action)
    }

    private fun drive(convoys: Int, attended: Map<String, Boolean>, going: Int = 3) = PastDrive.of(
        "m", "Run", 0, "Woodlands",
        listOf(Rsvp("Kai", "", RsvpStatus.GOING, "u1"), Rsvp("Bo", "", RsvpStatus.GOING, "u2"), Rsvp("Al", "", RsvpStatus.GOING, "u3")).take(going),
        convoys, attended, emptyMap(),
    )

    @Test
    fun theHeadlineIsGreenOnlyWhenEveryoneWhoCameArrived() {
        assertTrue(drive(1, mapOf("u1" to true, "u2" to true)).headlineIsGood)
        assertFalse(drive(1, mapOf("u1" to true, "u2" to false)).headlineIsGood)
        assertFalse(drive(1, emptyMap()).headlineIsGood) // nobody recorded
        assertFalse(drive(0, emptyMap()).headlineIsGood) // no convoy
    }

    @Test
    fun pastDriveDatesReadTheSameOnBothPhones() {
        // 2026-12-13 23:30 UTC is Monday 14 December in Singapore.
        val ms = 1_797_204_600_000L
        assertEquals("SUN 13 DEC 2026", driveDate(ms, TimeZone.UTC))
        assertEquals("MON 14 DEC 2026", driveDate(ms, TimeZone.of("Asia/Singapore")))
        assertEquals("THU 1 JAN 1970", driveDate(0, TimeZone.UTC))
    }

    @Test
    fun pastDrivesIsOfferedOnlyToOrganisersOnline() {
        assertTrue(PastDrive.showEntry(online = true, organisesListed = true, organisedBefore = false))
        assertTrue(PastDrive.showEntry(online = true, organisesListed = false, organisedBefore = true))
        assertFalse(PastDrive.showEntry(online = true, organisesListed = false, organisedBefore = false))
        assertFalse(PastDrive.showEntry(online = false, organisesListed = true, organisedBefore = true))
    }

    @Test
    fun startTimesMoveInQuarterHours() {
        assertEquals(7 * 60 + 15, StartTimes.step(7 * 60, 1))
        assertEquals(6 * 60 + 45, StartTimes.step(7 * 60, -1))
        assertEquals(23 * 60 + 45, StartTimes.step(0, -1))
        assertEquals(0, StartTimes.step(23 * 60 + 45, 1))
        assertEquals(7 * 60 + 15, StartTimes.step(7 * 60 + 7, 1)) // snaps to the step
        assertEquals("7 am", StartTimes.label(7 * 60))
        assertEquals("7:15 am", StartTimes.label(7 * 60 + 15))
        assertEquals("12 pm", StartTimes.label(12 * 60))
        assertEquals("12:45 am", StartTimes.label(45))
        assertEquals("11:30 pm", StartTimes.label(23 * 60 + 30))
    }

    @Test
    fun directionsAreNamedForTheStopTheyLeadTo() {
        val stop = Place("Shell Bukit Timah", LatLng(1.30, 103.815))
        val s = ConvoyState(
            route, listOf(Car("me", "Kai", 100.0, 50.0)), 600.0, myCarId = "me",
            destinationName = "Woodlands", meetingPointName = "Marina Bay", stops = listOf(stop),
        )
        assertEquals("Shell Bukit Timah", LocationNotice.directionsTarget(s))
        assertEquals("Marina Bay", LocationNotice.directionsTarget(s.copy(phase = ConvoyPhase.GATHERING)))
        // Once under way, the place comes from its position in the list of targets.
        val targets = s.navigationPoints
        assertEquals(listOf("Shell Bukit Timah", "Woodlands"), targets.map { it.name })
        assertEquals("Shell Bukit Timah", LocationNotice.currentTarget(targets, remaining = 2))
        assertEquals("Woodlands", LocationNotice.currentTarget(targets, remaining = 1))
        assertNull(LocationNotice.currentTarget(targets, remaining = 0))
        assertNull(LocationNotice.currentTarget(targets, remaining = 3)) // a count that doesn't fit
    }

    @Test
    fun aLoopMeetIsNamedForItsFinishNotItsMeetingPoint() {
        // Out to a stop and back to where it started: the finish is the meeting point's spot.
        val loop = Route(listOf(LatLng(1.30, 103.80), LatLng(1.30, 103.83), LatLng(1.31, 103.83), LatLng(1.30, 103.80)))
        val stop = Place("Changi Village", LatLng(1.30, 103.83))
        val via = LatLng(1.31, 103.83)
        val s = ConvoyState(
            loop, listOf(Car("me", "Kai", 100.0, 50.0)), 600.0, myCarId = "me",
            destinationName = "Back at Marina Bay", meetingPointName = "Marina Bay", stops = listOf(stop), via = listOf(via),
        )
        val targets = s.navigationPoints
        assertEquals(listOf("Changi Village", "", "Back at Marina Bay"), targets.map { it.name })
        assertEquals("Changi Village", LocationNotice.currentTarget(targets, remaining = 3))
        // Heading for the pass-through point, the next named place is the finish, never "Marina Bay".
        assertEquals("Back at Marina Bay", LocationNotice.currentTarget(targets, remaining = 2))
        assertEquals("Back at Marina Bay", LocationNotice.currentTarget(targets, remaining = 1))
    }

    @Test
    fun practiceConvoysAskToEndThePractice() {
        // Even when you are not the leader, End stops the whole simulated drive.
        val practice = convoy(me = "b", leader = "a")
        assertEquals(EndConvoyText.END_PRACTICE, EndConvoyText.forState(practice, practice = true))
        assertEquals(EndConvoyText.LEAVE, EndConvoyText.forState(practice, practice = false))
    }
}
