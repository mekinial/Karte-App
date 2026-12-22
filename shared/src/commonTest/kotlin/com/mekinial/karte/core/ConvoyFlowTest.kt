package com.mekinial.karte.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConvoyFlowTest {
    private val path = SampleMeets.sundayRunPath

    /** The point [sixths]/6 of the way along the route (0 = start, 6 = finish). */
    private fun p(sixths: Int): LatLng = Route(path).let { it.pointAt(it.lengthMeters * sixths / 6) }
    private val route = Route(path)
    private fun car(id: String, meters: Double, kmh: Double = 60.0) = Car(id, id, meters, kmh)

    @Test
    fun aSlowGapSplitsTheConvoyEvenWhenItIsShort() {
        // 400 m at 20 km/h takes 72 s: fine by distance, too long by time.
        val cars = listOf(car("a", 1000.0, kmh = 20.0), car("b", 600.0, kmh = 20.0))
        assertEquals(GapStatus.Together, GapDetector.check(cars, 600.0))
        assertIs<GapStatus.Spread>(GapDetector.check(cars, 600.0, maxGapSeconds = 60.0))
    }

    @Test
    fun theCarAheadSlowingForALightDoesNotSplitTheConvoy() {
        // 500 m, closed in 30 s at the 60 km/h the car behind is doing, however slowly the one ahead goes.
        val cars = listOf(car("a", 1000.0, kmh = 5.0), car("b", 500.0))
        assertEquals(GapStatus.Together, GapDetector.check(cars, 600.0, maxGapSeconds = 90.0))
    }

    @Test
    fun aParkedCarAheadDoesNotMakeTheTimeGapEndless() {
        val gap = Gap(car("a", 300.0, kmh = 0.0), car("b", 0.0), 300.0)
        assertEquals("300 m (about 20 s)", formatGap(gap)) // at the speed of the car behind
        val bothStopped = Gap(car("a", 300.0, kmh = 0.0), car("b", 0.0, kmh = 0.0), 300.0)
        assertEquals(54.0, bothStopped.seconds, 0.1) // timed at the 20 km/h floor
        assertEquals("300 m", formatGap(bothStopped)) // no time shown: it would mean nothing
    }

    @Test
    fun theLeaderIsToldWhatToDoOnlyWhenTheConvoySplits() {
        val together = ConvoyState(route, listOf(car("a", 900.0), car("b", 700.0)), 600.0, leaderCarId = "a", myCarId = "a")
        assertNull(together.leaderPrompt)
        assertTrue(together.amLeader)
        val split = together.copy(cars = listOf(car("a", 3000.0), car("b", 700.0)))
        assertEquals("Slow down or pull over: 1 car fell behind, b is 2.3 km back", split.leaderPrompt)
    }

    @Test
    fun theCarBehindIsToldToCatchUpEvenWhenItLeads() {
        // The organiser ("a") fell behind: no "slow down" for them, a "catch up" instead.
        val state = ConvoyState(route, listOf(car("a", 700.0), car("b", 3000.0)), 600.0, leaderCarId = "a", myCarId = "a")
        assertNull(state.leaderPrompt)
        assertEquals("You're 2.3 km behind b. Catch up safely", state.myPrompt)
        // Someone in the middle of a together convoy is told nothing.
        assertNull(state.copy(cars = listOf(car("a", 900.0), car("b", 800.0)), myCarId = "b").myPrompt)
    }

    @Test
    fun gatheringAndEndedNeverRaiseAnAlert() {
        val spreadOut = listOf(car("a", 5000.0), car("b", 0.0))
        val gathering = ConvoyState(route, spreadOut, 600.0, phase = ConvoyPhase.GATHERING, meetingPointName = "Marina Bay", checkedInIds = setOf("a"))
        assertTrue(gathering.isTogether)
        assertEquals("Gathering at Marina Bay", gathering.statusTitle)
        assertEquals("1 of 2 here", gathering.statusDetail)
        val ended = gathering.copy(phase = ConvoyPhase.ENDED)
        assertEquals("Convoy ended", ended.statusTitle)
        assertEquals("Location sharing is off", ended.statusDetail)
    }

    @Test
    fun handOffGoesThroughTheStopsStillAhead() {
        val fuel = Place("Fuel stop", LatLng(1.36, 103.83)) // Thomson, beside the route
        val state = ConvoyState(route, listOf(car("a", 0.0)), 600.0, stops = listOf(fuel), destinationName = "Woodlands")
        assertEquals("Fuel stop", state.nextTargetName)
        assertEquals("https://waze.com/ul?ll=1.36,103.83&navigate=yes", state.wazeUrl)
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&destination=1.442789,103.769384&waypoints=1.36,103.83&travelmode=driving&dir_action=navigate",
            state.googleMapsUrl,
        )
        // Once past the stop, only the finish is left.
        val past = state.copy(cars = listOf(car("a", route.project(p(4)).metersAlong)))
        assertEquals("Woodlands", past.nextTargetName)
        assertFalse(past.googleMapsUrl.contains("waypoints"))
    }

    @Test
    fun theSimulatedConvoyGathersSetsOffAndEnds() {
        val meet = SampleMeets.sundayRun(0).withRsvp(Rsvp(ConvoySimulator.ME, "My car", RsvpStatus.GOING))
        ConvoySimulator.startConvoy(meet)
        val gathering = ConvoySimulator.current()
        assertTrue(gathering.isGathering)
        assertEquals("car-aisha", gathering.leaderCarId)
        assertNotNull(gathering.myCarId)

        // A GPS fix far from the meeting point doesn't check you in; one at it does.
        assertFalse(ConvoySimulator.updateMyPosition(p(6)))
        assertTrue(ConvoySimulator.updateMyPosition(p(0)))
        assertTrue(ConvoySimulator.MY_CAR_ID in ConvoySimulator.current().checkedInIds)

        ConvoySimulator.setOff()
        val driving = ConvoySimulator.current()
        assertEquals(ConvoyPhase.DRIVING, driving.phase)
        assertTrue(driving.messages.first().startsWith("Setting off without"))

        ConvoySimulator.endConvoy()
        assertTrue(ConvoySimulator.current().isEnded)
        assertFalse(ConvoySimulator.updateMyPosition(p(1)))
    }
}
