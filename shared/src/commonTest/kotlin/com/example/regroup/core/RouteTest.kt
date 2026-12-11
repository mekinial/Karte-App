package com.example.regroup.core

import kotlin.test.Test
import kotlin.test.assertEquals

class RouteTest {
    private val route = Route(listOf(LatLng(0.0, 0.0), LatLng(0.0, 1.0), LatLng(1.0, 1.0)))

    @Test
    fun oneDegreeOfLongitudeAtTheEquatorIsAbout111Km() {
        assertEquals(111_195.0, distanceMeters(LatLng(0.0, 0.0), LatLng(0.0, 1.0)), 50.0)
    }

    @Test
    fun pointsArePlacedAlongTheRouteAndClampedAtTheEnds() {
        val p = route.pointAt(route.lengthMeters / 4) // halfway along the first leg
        assertEquals(0.0, p.lat, 1e-6)
        assertEquals(0.5, p.lng, 1e-3)
        assertEquals(LatLng(0.0, 0.0), route.pointAt(-10.0))
        val end = route.pointAt(route.lengthMeters + 10.0)
        assertEquals(1.0, end.lat, 1e-9)
        assertEquals(1.0, end.lng, 1e-9)
    }

    @Test
    fun gpsFixesSnapOntoTheNearestLeg() {
        val short = Route(listOf(LatLng(1.30, 103.80), LatLng(1.30, 103.81), LatLng(1.31, 103.81)))
        val firstLegLength = distanceMeters(LatLng(1.30, 103.80), LatLng(1.30, 103.81))
        // Just north of the middle of the first leg.
        val onFirstLeg = short.project(LatLng(1.3002, 103.805))
        assertEquals(firstLegLength / 2, onFirstLeg.metersAlong, 5.0)
        assertEquals(22.0, onFirstLeg.metersOffRoute, 2.0)
        // Beyond the end clamps to the end.
        val pastEnd = short.project(LatLng(1.32, 103.81))
        assertEquals(short.lengthMeters, pastEnd.metersAlong, 1.0)
    }

    @Test
    fun parkedCarsAtTheEndAreNotCountedAsCutOff() {
        val r = Route(listOf(LatLng(0.0, 0.0), LatLng(0.0, 0.01)))
        val end = r.lengthMeters
        val state = ConvoyState(r, listOf(Car("a", "A", end, 0.0), Car("b", "B", end - 900, 50.0)), 500.0)
        assertEquals("Convoy together", state.statusTitle)
        assertEquals("1 of 2 at Destination", state.statusDetail)
        val all = state.copy(cars = state.cars.map { it.copy(metersAlongRoute = end) })
        assertEquals("Everyone's arrived", all.statusTitle)
    }
}
