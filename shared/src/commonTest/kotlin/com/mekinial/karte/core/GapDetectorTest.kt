package com.mekinial.karte.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class GapDetectorTest {
    private fun car(id: String, meters: Double) = Car(id, id, meters, 60.0)

    @Test
    fun oneCarIsAlwaysTogether() {
        assertEquals(GapStatus.Together, GapDetector.check(listOf(car("a", 0.0)), 500.0))
    }

    @Test
    fun smallGapsAreTogether() {
        val cars = listOf(car("a", 1000.0), car("b", 700.0), car("c", 300.0))
        assertEquals(GapStatus.Together, GapDetector.check(cars, 500.0))
    }

    @Test
    fun aBigGapCutsOffEveryCarBehindIt() {
        val cars = listOf(car("c", 100.0), car("a", 2000.0), car("b", 1800.0), car("d", 0.0))
        val status = assertIs<GapStatus.Spread>(GapDetector.check(cars, 500.0))
        assertEquals(listOf("c", "d"), status.cutOff.map { it.id })
        assertEquals("b", status.widest.ahead.id)
        assertEquals("c", status.widest.behind.id)
        assertEquals(1700.0, status.widest.meters, 0.001)
    }

    @Test
    fun aGapExactlyAtTheLimitStillCountsAsTogether() {
        val cars = listOf(car("a", 500.0), car("b", 0.0))
        assertEquals(GapStatus.Together, GapDetector.check(cars, 500.0))
    }

    @Test
    fun stateGivesTheSameWordsToBothApps() {
        val route = Route(listOf(LatLng(0.0, 0.0), LatLng(0.0, 1.0)))
        val state = ConvoyState(route, listOf(car("a", 2000.0), car("b", 750.0)), 500.0)
        assertEquals("1 car cut off", state.statusTitle)
        assertEquals("b is 1.3 km (about 1 min) behind a", state.statusDetail)
        assertEquals(setOf("b"), state.cutOffIds)
    }

    @Test
    fun distancesAreFormattedForDrivers() {
        assertEquals("450 m", formatDistance(450.4))
        assertEquals("1.0 km", formatDistance(1000.0))
        assertEquals("12.3 km", formatDistance(12_340.0))
    }

    @Test
    fun aSplitIsOverOnlyOnceTheGapHasClearlyClosed() {
        fun cars(gap: Double) = listOf(car("a", 5000.0), car("b", 5000.0 - gap), car("c", 5000.0 - gap - 480.0))
        val split = assertIs<GapStatus.Spread>(GapDetector.check(cars(620.0), 600.0))
        assertEquals(setOf("a|b,c"), split.breaks)
        val closing = assertIs<GapStatus.Spread>(GapDetector.check(cars(470.0), 600.0, brokenBefore = split.breaks))
        assertEquals("b", closing.firstBreak.behind.id)
        // The other gap, just as wide, was never a split.
        assertEquals(setOf("a|b,c"), closing.breaks)
        assertEquals(GapStatus.Together, GapDetector.check(cars(440.0), 600.0, brokenBefore = closing.breaks))
    }

    @Test
    fun carsSwappingPlacesDontEndASplitAndACarBetweenDoes() {
        val split = assertIs<GapStatus.Spread>(GapDetector.check(listOf(car("a", 5000.0), car("b", 4390.0), car("c", 4385.0)), 600.0))
        val swapped = listOf(car("a", 5000.0), car("b", 4405.0), car("c", 4410.0))
        assertIs<GapStatus.Spread>(GapDetector.check(swapped, 600.0, brokenBefore = split.breaks))
        // C was 1000 m behind A; now X, heard from again, turns out to be halfway.
        val far = assertIs<GapStatus.Spread>(GapDetector.check(listOf(car("a", 5000.0), car("c", 4000.0)), 600.0))
        val joined = listOf(car("a", 5000.0), car("x", 4500.0), car("c", 4000.0))
        assertEquals(GapStatus.Together, GapDetector.check(joined, 600.0, brokenBefore = far.breaks))
    }
}
