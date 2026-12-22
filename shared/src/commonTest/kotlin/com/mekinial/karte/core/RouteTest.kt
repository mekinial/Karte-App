package com.mekinial.karte.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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

    @Test
    fun aPlaceAfterTheTurningPointIsOnTheWayBack() {
        // Out east for about 11 km and back on the same road.
        val out = (0..10).map { LatLng(1.30, 103.70 + it * 0.01) }
        val route = Route(out + out.reversed().drop(1))
        val along = route.alongInOrder(listOf(LatLng(1.3002, 103.80), LatLng(1.3003, 103.74)))
        assertEquals(11_130.0, along[0], 60.0)
        assertEquals(17_800.0, along[1], 100.0)
    }

    @Test
    fun aStopAtTheEndOfALoopIsNotTakenForPassedAtTheStart() {
        // Out on one road; the way home joins it again for the last stretch, where the fuel stop is.
        val route = Route(listOf(LatLng(1.30, 103.70), LatLng(1.30, 103.80), LatLng(1.35, 103.80), LatLng(1.35, 103.74), LatLng(1.30, 103.74), LatLng(1.30, 103.71)))
        val bends = listOf(LatLng(1.30, 103.80), LatLng(1.35, 103.80), LatLng(1.35, 103.74), LatLng(1.30, 103.74))
        val fuel = Place("Fuel", LatLng(1.3003, 103.725))
        fun at(meters: Double) = ConvoyState(route, listOf(Car("me", "Me", meters, 60.0)), 600.0, myCarId = "me", stops = listOf(fuel), via = bends, destinationName = "Home", phase = ConvoyPhase.DRIVING)
        // Karte made the route past it at the start or at the end; either way the stop comes once, in its place.
        val names = at(0.0).navigationPoints.map { it.name }
        assertEquals(1, names.count { it == "Fuel" })
        assertEquals("Home", names.last())
        assertEquals("Home", at(route.lengthMeters - 200).nextTargetName)
    }

    @Test
    fun aStopListedOutOfOrderIsStillPutWhereItIs() {
        val route = Route((0..10).map { LatLng(1.30, 103.70 + it * 0.01) })
        val along = route.alongInOrder(listOf(LatLng(1.30, 103.78), LatLng(1.30, 103.72)))
        assertTrue(along[0] > 8_000 && along[1] < 3_000, "$along")
    }

    @Test
    fun twoStopsAtOneRestAreaStayOnTheWayOut() {
        val out = (0..10).map { LatLng(1.30, 103.70 + it * 0.01) }
        val route = Route(out + out.reversed().drop(1))
        // The toilets are a little before the petrol pumps.
        val along = route.alongInOrder(listOf(LatLng(1.3003, 103.7302), LatLng(1.3003, 103.7300)))
        assertTrue(along.all { it < 4_000 }, "$along")
    }
}
