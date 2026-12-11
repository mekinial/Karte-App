package com.example.regroup.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PolylineTest {
    @Test
    fun decodesGooglesExample() {
        // The worked example from Google's polyline format docs (5 decimal places).
        val points = decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@", precision = 5)
        assertEquals(listOf(LatLng(38.5, -120.2), LatLng(40.7, -120.95), LatLng(43.252, -126.453)), points)
    }

    @Test
    fun practiceRoutesFollowRoads() {
        for (path in listOf(SampleRoutes.sundayRun, SampleRoutes.eastCoast, SampleRoutes.desaru)) {
            assertTrue(path.size > 100, "a road route has many bends, got ${path.size} points")
            // No long straight jumps: a car never cuts across a block.
            val longest = path.zipWithNext { a, b -> distanceMeters(a, b) }.max()
            assertTrue(longest < 2_000, "longest straight piece is ${longest.toInt()} m")
        }
        val sunday = SampleRoutes.sundayRun
        assertTrue(abs(sunday.first().lat - 1.2834) < 0.001 && abs(sunday.last().lat - 1.4430) < 0.001)
    }
}
