package com.example.regroup.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class RegroupDetectorTest {
    private fun car(id: String, meters: Double) = Car(id, id, meters, 60.0)

    @Test
    fun oneCarIsAlwaysTogether() {
        assertEquals(RegroupStatus.Together, RegroupDetector.check(listOf(car("a", 0.0)), 500.0))
    }

    @Test
    fun smallGapsAreTogether() {
        val cars = listOf(car("a", 1000.0), car("b", 700.0), car("c", 300.0))
        assertEquals(RegroupStatus.Together, RegroupDetector.check(cars, 500.0))
    }

    @Test
    fun aBigGapCutsOffEveryCarBehindIt() {
        val cars = listOf(car("c", 100.0), car("a", 2000.0), car("b", 1800.0), car("d", 0.0))
        val status = assertIs<RegroupStatus.Spread>(RegroupDetector.check(cars, 500.0))
        assertEquals(listOf("c", "d"), status.cutOff.map { it.id })
        assertEquals("b", status.widest.ahead.id)
        assertEquals("c", status.widest.behind.id)
        assertEquals(1700.0, status.widest.meters, 0.001)
    }

    @Test
    fun aGapExactlyAtTheLimitStillCountsAsTogether() {
        val cars = listOf(car("a", 500.0), car("b", 0.0))
        assertEquals(RegroupStatus.Together, RegroupDetector.check(cars, 500.0))
    }

    @Test
    fun stateGivesTheSameWordsToBothApps() {
        val route = Route(listOf(LatLng(0.0, 0.0), LatLng(0.0, 1.0)))
        val state = ConvoyState(route, listOf(car("a", 2000.0), car("b", 750.0)), 500.0)
        assertEquals("1 car(s) cut off", state.statusTitle)
        assertEquals("b is 1.3 km (about 1 min) behind a", state.statusDetail)
        assertEquals(setOf("b"), state.cutOffIds)
    }

    @Test
    fun distancesAreFormattedForDrivers() {
        assertEquals("450 m", formatDistance(450.4))
        assertEquals("1.0 km", formatDistance(1000.0))
        assertEquals("12.3 km", formatDistance(12_340.0))
    }
}
