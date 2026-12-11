package com.example.regroup.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MeetTest {
    private val here = LatLng(1.30, 103.85)
    private val there = LatLng(1.40, 103.80)

    private fun meet(maxCars: Int, vararg rsvps: Rsvp) = Meet(
        id = "m",
        title = "Test run",
        organiser = "A",
        startsAtEpochMs = 0,
        meetingPoint = Place("Start", here),
        stops = emptyList(),
        destination = Place("End", there),
        maxCars = maxCars,
        rsvps = rsvps.toList(),
    )

    private fun going(name: String) = Rsvp(name, "Car", RsvpStatus.GOING)

    @Test
    fun spotsCountOnlyPeopleGoing() {
        val m = meet(3, going("A"), Rsvp("B", "Car", RsvpStatus.MAYBE))
        assertEquals(2, m.spotsLeft)
        assertFalse(m.isFull)
    }

    @Test
    fun aFullMeetRefusesNewDrivers() {
        val m = meet(1, going("A"))
        assertTrue(m.isFull)
        assertFalse(m.canGo("B"))
        assertFailsWith<IllegalStateException> { m.withRsvp(going("B")) }
    }

    @Test
    fun aFullMeetStillTakesMaybesAndKeepsExistingSpots() {
        val m = meet(1, going("A"))
        assertTrue(m.canGo("A"))
        val withMaybe = m.withRsvp(Rsvp("B", "Car", RsvpStatus.MAYBE))
        assertEquals(1, withMaybe.maybe.size)
    }

    @Test
    fun answeringAgainReplacesTheEarlierAnswer() {
        val m = meet(5, going("A")).withRsvp(Rsvp("a", "Other car", RsvpStatus.NOT_GOING))
        assertEquals(1, m.rsvps.size)
        assertEquals(0, m.going.size)
        assertNull(meet(5).rsvpOf("A"))
    }

    @Test
    fun routeRunsThroughTheStopsWhenThereIsNoPath() {
        val stop = LatLng(1.35, 103.83)
        val m = meet(5).copy(stops = listOf(Place("Stop", stop)))
        assertEquals(listOf(here, stop, there), m.route.points)
    }

    @Test
    fun headCountUsesTheCheckInRadius() {
        val nearby = LatLng(here.lat + 0.0005, here.lng) // about 55 m away
        val farAway = LatLng(here.lat + 0.01, here.lng) // about 1.1 km away
        val count = CheckIn.headCount(listOf("A", "B", "C"), here, mapOf("A" to nearby, "B" to farAway))
        assertEquals(listOf("A"), count.arrived)
        assertEquals(listOf("B", "C"), count.missing)
        assertEquals("1 of 3 here", count.summary)
    }

    private val start = KnownPlaces.all[0]
    private val end = KnownPlaces.all[3]
    private fun draft(title: String = "Coffee run", startsAt: Long = 10_000) =
        MeetDraft(title, startsAt, start, end, emptyList(), maxCars = 8, notes = " ")

    @Test
    fun aDraftListsWhatIsMissing() {
        val empty = MeetDraft(" ", 0, null, null, emptyList(), 1, "")
        assertEquals(
            listOf("Give the meet a name", "Pick a time in the future", "Choose where to meet", "Choose where it ends", "Allow between 2 and 50 cars"),
            empty.problems(nowEpochMs = 0),
        )
        assertEquals(emptyList(), draft().problems(nowEpochMs = 0))
        val loop = draft().copy(destination = start)
        assertEquals(listOf("Start and finish are the same place: add a stop"), loop.problems(0))
    }

    @Test
    fun creatingAMeetPutsTheOrganiserInAndKeepsIdsUnique() {
        MeetStore.load(0)
        val first = MeetStore.create(draft("Coffee Run!"), "You", "My car", nowEpochMs = 0)!!
        val second = MeetStore.create(draft("coffee run"), "You", "My car", nowEpochMs = 0)!!
        assertEquals("coffee-run", first.id)
        assertEquals("coffee-run-2", second.id)
        assertEquals(listOf("You"), first.going.map { it.driver })
        assertEquals("", first.notes)
        assertNull(MeetStore.create(draft(" "), "You", "My car", nowEpochMs = 0))
        val starts = MeetStore.current().map { it.startsAtEpochMs }
        assertEquals(starts.sorted(), starts)
    }

    @Test
    fun theStoreRefusesASpotWhenFull() {
        MeetStore.load(0)
        val full = MeetStore.current().first { it.isFull }
        assertFalse(MeetStore.rsvp(full.id, going("Newcomer")))
        val open = MeetStore.current().first { !it.isFull }
        assertTrue(MeetStore.rsvp(open.id, going("Newcomer")))
        assertEquals(RsvpStatus.GOING, MeetStore.meet(open.id)?.rsvpOf("Newcomer")?.status)
    }

    @Test
    fun onlyTheOrganiserCanCancelAMeet() {
        MeetStore.load(0)
        val mine = MeetStore.create(draft("Cancel me"), MeetStore.myName(), "My car", nowEpochMs = 0)!!
        val someoneElses = MeetStore.current().first { it.organiser != MeetStore.myName() }
        MeetStore.cancel(someoneElses.id)
        assertTrue(MeetStore.meet(someoneElses.id) != null, "a meet you don't organise stays")
        MeetStore.cancel(mine.id)
        assertNull(MeetStore.meet(mine.id))
    }

    @Test
    fun twoDriversWithTheSameNameKeepTheirOwnAnswers() {
        val meet = MeetStore.create(draft("Same names"), "Org", "Car", nowEpochMs = 0)!!
            .withRsvp(Rsvp("Alex", "Civic", RsvpStatus.GOING, userId = "u1"))
            .withRsvp(Rsvp("Alex", "Supra", RsvpStatus.MAYBE, userId = "u2"))
        assertEquals("Civic", meet.rsvpOf("Alex", "u1")?.car)
        assertEquals("Supra", meet.rsvpOf("Alex", "u2")?.car)
        assertEquals(1, meet.maybe.size)
    }

    @Test
    fun errorsAreShortAndPlain() {
        val e = RuntimeException("Request failed\nhttp 400 {\"message\":\"You can create up to 10 meets a day\",\"code\":\"P0001\"}")
        assertEquals("You can create up to 10 meets a day", plain(e))
        assertEquals("no connection", plain(RuntimeException("Unable to resolve host xyz")))
    }

    @Test
    fun organisersCanMoveAMeetButNotBelowTheCarsGoing() {
        MeetStore.load(0)
        val meet = MeetStore.create(draft("Edit me"), MeetStore.myName(), "My car", nowEpochMs = 0)!!
        MeetStore.rsvp(meet.id, going("Friend"))
        val later = meet.startsAtEpochMs + 3_600_000
        assertFalse(MeetStore.edit(meet.id, later, maxCars = 1, notes = "", nowEpochMs = 0))
        assertTrue(MeetStore.edit(meet.id, later, maxCars = 2, notes = "  Bring snacks ", nowEpochMs = 0))
        val edited = MeetStore.meet(meet.id)!!
        assertEquals(later, edited.startsAtEpochMs)
        assertEquals("Bring snacks", edited.notes)
        val someoneElses = MeetStore.current().first { it.organiser != MeetStore.myName() }
        assertFalse(MeetStore.edit(someoneElses.id, later, 10, "", nowEpochMs = 0))
    }
}
