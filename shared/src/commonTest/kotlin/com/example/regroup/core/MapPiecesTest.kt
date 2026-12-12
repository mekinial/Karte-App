package com.example.regroup.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MapPiecesTest {
    // East along the equator for one degree, then north for one degree.
    private val route = Route(listOf(LatLng(0.0, 0.0), LatLng(0.0, 1.0), LatLng(1.0, 1.0)))
    private val leg = route.lengthMeters / 2

    @Test
    fun aSliceKeepsTheCornerAndCutsItsEndsExactly() {
        val s = route.slice(leg / 2, leg * 1.5)
        assertEquals(3, s.size)
        assertEquals(0.5, s.first().lng, 1e-3)
        assertEquals(LatLng(0.0, 1.0), s[1])
        assertEquals(0.5, s.last().lat, 1e-3)
        assertTrue(route.slice(100.0, 100.5).isEmpty())
    }

    @Test
    fun theHeadingFollowsTheRoad() {
        assertEquals(90.0, route.headingAt(leg / 2), 0.5) // east
        assertEquals(0.0, route.headingAt(leg * 1.5) % 360.0, 0.5) // north
    }

    @Test
    fun theRouteSplitsIntoDrivenConvoyAndAhead() {
        val cars = listOf(Car("a", "aisha", leg * 1.2, 50.0), Car("b", "Ben", leg * 0.5, 50.0))
        val driving = ConvoyState(route, cars, maxGapMeters = 1e9, phase = ConvoyPhase.DRIVING)
        assertEquals(0.5, driving.drivenLine.last().lng, 1e-3)
        assertEquals(LatLng(0.0, 1.0), driving.convoyLine[1])
        assertEquals(LatLng(1.0, 1.0), driving.aheadLine.last())
        assertEquals("b", driving.tailCarId)
        assertEquals("A", cars[0].initial)

        val gathering = driving.copy(phase = ConvoyPhase.GATHERING)
        assertTrue(gathering.drivenLine.isEmpty())
        assertTrue(gathering.convoyLine.isEmpty())
        assertEquals(route.points, gathering.aheadLine)
        assertNull(gathering.tailCarId)
    }

    @Test
    fun fuelStopsGetAFuelMarker() {
        val markers = routeMarkersFor(
            Place("Marina Bay car park", LatLng(0.0, 0.0)),
            listOf(Place("Fuel stop, Thomson", LatLng(0.0, 0.5)), Place("Lookout", LatLng(0.0, 0.7))),
            Place("Woodlands", LatLng(1.0, 1.0)),
        )
        assertEquals(
            listOf(MarkerKind.MEETING_POINT, MarkerKind.FUEL, MarkerKind.STOP, MarkerKind.FINISH),
            markers.map { it.kind },
        )
    }

    @Test
    fun bunchedCarsShareOneLabel() {
        val cars = listOf(
            Car("a", "Aisha", 1000.0, 50.0),
            Car("b", "Ben", 980.0, 50.0),
            Car("c", "Chen", 950.0, 50.0),
            Car("d", "Dev", 500.0, 50.0),
        )
        val state = ConvoyState(route, cars, maxGapMeters = 1e9, phase = ConvoyPhase.DRIVING, leaderCarId = "a")
        val labels = state.mapLabels
        assertEquals("Aisha · lead +2", labels["c"])
        assertEquals("", labels["a"])
        assertEquals("", labels["b"])
        assertEquals("Dev · last", labels["d"])
        assertEquals("You +2", state.copy(myCarId = "b").mapLabels["c"])
    }

    @Test
    fun carsParkedTogetherDrawAsOneBadge() {
        // Six cars in one car park, a few metres apart.
        val cars = (0 until 6).map { Car("c$it", "Driver $it", 10.0 - it * 2, 0.0) }
        val state = ConvoyState(route, cars, maxGapMeters = 600.0, phase = ConvoyPhase.GATHERING, leaderCarId = "c0")
        assertEquals(setOf("c1", "c2", "c3", "c4", "c5"), state.mapHiddenIds)
        // The label goes on the one badge that is drawn.
        assertEquals("Driver 0 · lead +5", state.mapLabels["c0"])
        // Your own car is always drawn.
        val mine = state.copy(myCarId = "c3")
        assertEquals(setOf("c1", "c2", "c4", "c5"), mine.mapHiddenIds)
        assertEquals("You +5", mine.mapLabels["c3"])
    }
}
