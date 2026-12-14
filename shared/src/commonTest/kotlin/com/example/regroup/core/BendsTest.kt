package com.example.regroup.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BendsTest {
    // About 1.1 km east, then a right-angle turn and 1.1 km north.
    private val corner = Route(listOf(LatLng(1.30, 103.80), LatLng(1.30, 103.81), LatLng(1.31, 103.81)))

    @Test
    fun aStraightRoadHasNoBends() {
        assertEquals(emptyList(), Route(listOf(LatLng(1.30, 103.80), LatLng(1.30, 103.83))).bends)
    }

    @Test
    fun aGentleSweepIsNotABend() {
        // Turns 20 degrees: a curve on a highway, not a corner.
        val sweep = Route(listOf(LatLng(1.30, 103.80), LatLng(1.30, 103.81), LatLng(1.3036, 103.82)))
        assertEquals(emptyList(), sweep.bends)
    }

    @Test
    fun aRightAngleIsOneBendAroundTheCorner() {
        val bends = corner.bends
        assertEquals(1, bends.size)
        val firstLeg = distanceMeters(LatLng(1.30, 103.80), LatLng(1.30, 103.81))
        val bend = bends.single()
        assertTrue(bend.startMeters < firstLeg && bend.endMeters > firstLeg)
        assertTrue(bend.endMeters - bend.startMeters < 100)
        assertEquals(false, bend.hairpin)
    }

    @Test
    fun aTurnBackIsAHairpin() {
        val hairpin = Route(listOf(LatLng(1.30, 103.80), LatLng(1.30, 103.81), LatLng(1.3002, 103.81), LatLng(1.3002, 103.80)))
        assertTrue(hairpin.bends.any { it.hairpin })
    }

    @Test
    fun bendsBehindTheFrontCarAreNoLongerDrawn() {
        val leg = distanceMeters(LatLng(1.30, 103.80), LatLng(1.30, 103.81))
        val before = ConvoyState(corner, listOf(Car("a", "Aisha", leg * 0.5, 50.0)), maxGapMeters = 1e9, phase = ConvoyPhase.DRIVING)
        assertEquals(1, before.bendLines.size)
        val past = ConvoyState(corner, listOf(Car("a", "Aisha", leg * 1.5, 50.0)), maxGapMeters = 1e9, phase = ConvoyPhase.DRIVING)
        assertEquals(emptyList(), past.bendLines)
    }
}
