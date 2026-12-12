package com.example.regroup.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PastDrivesTest {
    private val route = Route(listOf(LatLng(1.30, 103.80), LatLng(1.30, 103.83)))

    private fun state(meters: Double, phase: ConvoyPhase = ConvoyPhase.DRIVING, gps: Boolean = true) = ConvoyState(
        route, listOf(Car("me", "Kai", meters, 50.0), Car("b", "Bo", 0.0, 50.0)), 600.0,
        phase = phase, myCarId = "me", myPositionFromGps = gps,
    )

    @Test
    fun recordsComingOnceThenArrivingOnce() {
        val t = AttendanceTracker()
        assertEquals(emptyList(), t.steps(state(0.0, ConvoyPhase.GATHERING)))
        assertEquals(emptyList(), t.steps(state(100.0, gps = false)))
        assertEquals(listOf(AttendanceTracker.Step.CAME), t.steps(state(100.0)))
        assertEquals(emptyList(), t.steps(state(500.0)))
        assertEquals(listOf(AttendanceTracker.Step.ARRIVED), t.steps(state(route.lengthMeters)))
        assertEquals(emptyList(), t.steps(state(route.lengthMeters)))
        t.reset()
        assertEquals(listOf(AttendanceTracker.Step.CAME, AttendanceTracker.Step.ARRIVED), t.steps(state(route.lengthMeters)))
    }

    @Test
    fun countsWhoCameAndWhoDidNot() {
        val going = listOf(
            Rsvp("Kai", "GR86", RsvpStatus.GOING, "u1"),
            Rsvp("Bo", "Civic", RsvpStatus.GOING, "u2"),
            Rsvp("Al", "", RsvpStatus.GOING, "u3"),
        )
        val d = PastDrive.of("m", "Sunday run", 0, "Woodlands", going, convoys = 1,
            attended = mapOf("u1" to true, "u2" to false), names = mapOf("u1" to "Kai"))
        assertEquals("2 of 3 came", d.headline)
        assertEquals("1 reached Woodlands", d.detail)
        assertEquals(listOf("Al"), d.noShows)
        assertEquals(listOf("Kai", "Bo"), d.came.map { it.name })
        assertEquals("Civic", d.came[1].car)
        assertTrue(d.came[0].arrived)

        val everyone = PastDrive.of("m", "Run", 0, "Woodlands", going.take(1), 1, mapOf("u1" to true), emptyMap())
        assertEquals("Everyone reached Woodlands", everyone.detail)

        val none = PastDrive.of("m", "Run", 0, "Woodlands", going, 0, emptyMap(), emptyMap())
        assertFalse(none.convoyStarted)
        assertEquals("No convoy", none.headline)
    }
}
