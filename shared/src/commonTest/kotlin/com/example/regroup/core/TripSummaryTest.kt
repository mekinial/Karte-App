package com.example.regroup.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TripSummaryTest {
    private val route = Route(SampleMeets.sundayRunPath)
    private fun state(phase: ConvoyPhase, vararg meters: Double) = ConvoyState(
        route, meters.mapIndexed { i, m -> Car("c$i", "Driver $i", m, 60.0) }, 600.0,
        phase = phase, destinationName = "Woodlands waterfront",
    )

    @Test
    fun sumsUpTheDrive() {
        var now = 0L
        val rec = TripRecorder { now }
        rec.record(state(ConvoyPhase.GATHERING, 0.0, 0.0, 0.0))
        rec.record(state(ConvoyPhase.DRIVING, 100.0, 50.0, 0.0))
        now = 10 * 60_000L
        rec.record(state(ConvoyPhase.DRIVING, 3000.0, 2900.0, 1000.0)) // split
        rec.record(state(ConvoyPhase.DRIVING, 4000.0, 3900.0, 3800.0)) // back together
        rec.record(state(ConvoyPhase.DRIVING, 9000.0, 8900.0, 7000.0)) // split again
        now = 46 * 60_000L
        val end = route.lengthMeters
        val trip = rec.record(state(ConvoyPhase.ENDED, end, end, end)).trip!!
        assertEquals("Everyone made it to Woodlands waterfront", trip.headline)
        assertEquals("Split up twice", trip.regroupLine)
        assertEquals("46 min", trip.durationValue)
        assertEquals("25.9 km", trip.distanceValue)
        assertEquals("3", trip.carsValue)
    }

    @Test
    fun noSummaryIfTheConvoyNeverSetOff() {
        val rec = TripRecorder { 0L }
        rec.record(state(ConvoyPhase.GATHERING, 0.0))
        assertNull(rec.record(state(ConvoyPhase.ENDED, 0.0)).trip)
    }

    @Test
    fun longDrivesShowHours() {
        assertEquals("2 h 05", TripSummary(1.0, 125, 1, 1, 0, "X").durationValue)
        assertEquals("1 of 3 cars made it to X", TripSummary(1.0, 5, 3, 1, 0, "X").headline)
    }
}
