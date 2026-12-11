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
}
