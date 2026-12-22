package com.mekinial.karte.core

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The car screen while no convoy has been started. */
class CarIdleTest {
    private val hour = 60 * 60_000L
    private val now = 1_800_000_000_000L // Fri 15 Jan 2027, 08:00 UTC
    private fun meet(id: String, at: Long, demo: Boolean = false) = SampleMeets.sundayRun(at).copy(id = id, demo = demo)

    @Test
    fun showsTheSoonestMeetYouAreGoingTo() {
        val meets = listOf(
            meet("practice", now + hour, demo = true), meet("over", now - 5 * hour), meet("not-going", now + 2 * hour),
            meet("later", now + 50 * hour), meet("next", now + 20 * hour),
        )
        assertEquals("next", CarIdle.nextMeet(meets, now) { it.id != "not-going" }?.id)
        assertNull(CarIdle.nextMeet(meets, now) { false })
        // Running late: the meet that started an hour ago is still the one.
        assertEquals("late", CarIdle.nextMeet(meets + meet("late", now - hour), now) { it.id != "not-going" }?.id)
    }

    @Test
    fun saysWhichMeetAndWhen() {
        val utc = TimeZone.UTC
        assertEquals("Next: Sunrise run to Woodlands, today 11 am. Start it on your phone.", CarIdle.note(meet("a", now + 3 * hour), now, utc))
        assertEquals("Next: Sunrise run to Woodlands, tomorrow 8 am. Start it on your phone.", CarIdle.note(meet("a", now + 24 * hour), now, utc))
        assertEquals("Next: Sunrise run to Woodlands, Mon 18 Jan 8 am. Start it on your phone.", CarIdle.note(meet("a", now + 72 * hour), now, utc))
    }

    @Test
    fun nothingToWarnAboutAndDirectionsGoToTheMeetingPoint() {
        val next = CarIdle.stateFor(meet("a", now))
        assertTrue(next.isIdle && next.hasNextMeet && next.driveNotes.isEmpty())
        assertEquals("No convoy running", next.statusTitle)
        assertEquals("Marina Bay car park", next.nextTargetName)
        assertEquals(next.route.start, next.nextTarget)
        val none = CarIdle.stateFor(null)
        assertTrue(none.isIdle && none.driveNotes.isEmpty() && none.mapMarkers.isEmpty())
        assertFalse(none.hasNextMeet)
        // What the maps ask of it doesn't trip over a route with no length.
        assertTrue(none.aheadArrows.isEmpty() && none.bendLines.isEmpty())
        none.route.headingAt(0.0)
        none.route.slice(0.0, 0.0)
        assertNull(CarAlerts().next(none, 0))
    }

    private val driving = CarIdle.stateFor(meet("a", now)).copy(idleNote = null, phase = ConvoyPhase.DRIVING, cars = listOf(Car("a", "Aisha", 100.0, 70.0)))
    private val ended = driving.copy(phase = ConvoyPhase.ENDED)

    @Test
    fun aFinishedConvoyMakesWayForTheNextMeetAMinuteLater() {
        val finished = CarIdle.Finished()
        assertFalse(finished.isOld(driving, practice = false, now = now))
        assertFalse(finished.isOld(ended, practice = false, now = now + 15_000))
        assertFalse(finished.isOld(ended, practice = false, now = now + 60_000))
        assertTrue(finished.isOld(ended, practice = false, now = now + 75_000))
        assertTrue(finished.isOld(ended, practice = false, now = now + 90_000))
        // The next convoy shows at once.
        assertFalse(finished.isOld(driving, practice = false, now = now + 100_000))
        assertFalse(finished.isOld(ended, practice = false, now = now + 110_000))
    }

    @Test
    fun oneThatEndedBeforeTheCarConnectedIsNotShown() {
        assertTrue(CarIdle.Finished().isOld(ended, practice = false, now = now))
        // Also when the car was there for the drive, but not for its end (the next day).
        val finished = CarIdle.Finished()
        assertFalse(finished.isOld(driving, practice = false, now = now))
        assertTrue(finished.isOld(ended, practice = false, now = now + 24 * hour))
    }

    @Test
    fun aPracticeDriveIsOverWhenEveryoneIsThere() {
        val there = driving.copy(cars = listOf(Car("a", "Aisha", driving.route.lengthMeters, 0.0)))
        val finished = CarIdle.Finished()
        finished.isOld(driving, practice = true, now = now)
        assertFalse(finished.isOld(there, practice = true, now = now + 10_000))
        assertTrue(finished.isOld(there, practice = true, now = now + 70_000))
        // A real one ends by itself, or by the organiser.
        assertFalse(CarIdle.Finished().isOld(there, practice = false, now = now))
    }
}
