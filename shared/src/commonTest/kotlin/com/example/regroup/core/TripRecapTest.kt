package com.example.regroup.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TripRecapTest {
    private val route = Route((0..20).map { LatLng(1.30 + it * 0.001, 103.80 + it * 0.002) })

    private fun ended(meters: Double) = ConvoyState(
        route, listOf(Car("a", "Aisha", meters, 0.0)), 600.0,
        title = "Coast run", destinationName = "Changi", phase = ConvoyPhase.ENDED,
        trip = TripSummary(meters, 42, 5, 5, 1, "Changi"),
    )

    @Test
    fun theRouteFillsTheBoxAndNorthIsUp() {
        val recap = TripRecap.of(ended(route.lengthMeters), "Sun 13 Dec")!!
        val xs = recap.route.map { it.x }
        val ys = recap.route.map { it.y }
        assertTrue(xs.min() >= TripRecap.MAP_LEFT - 0.5f && xs.max() <= TripRecap.MAP_LEFT + TripRecap.MAP_WIDTH + 0.5f)
        assertTrue(ys.min() >= TripRecap.MAP_TOP - 0.5f && ys.max() <= TripRecap.MAP_TOP + TripRecap.MAP_HEIGHT + 0.5f)
        // The route heads north-east: it ends right of and above where it starts.
        assertTrue(recap.finish!!.x > recap.start!!.x)
        assertTrue(recap.finish!!.y < recap.start!!.y)
    }

    @Test
    fun onlyTheDrivenPartIsBright() {
        val half = TripRecap.of(ended(route.lengthMeters / 2), "Sun 13 Dec")!!
        val last = half.driven.last()
        val middle = half.route[10]
        assertTrue(kotlin.math.abs(last.x - middle.x) < 3 && kotlin.math.abs(last.y - middle.y) < 3, "$last vs $middle")
    }

    @Test
    fun figuresAndShareText() {
        val recap = TripRecap.of(ended(route.lengthMeters), "Sun 13 Dec")!!
        assertEquals(listOf("driven", "on the road", "cars", "regroup"), recap.stats.map { it.second })
        assertEquals("Everyone made it to Changi: ${recap.trip.distanceValue}, 5 cars. Coast run, driven together with Karte.", recap.shareText)
    }

    @Test
    fun noRecapBeforeTheEnd() {
        assertNull(TripRecap.of(ended(100.0).copy(trip = null), "x"))
        assertNotNull(TripRecap.of(ended(100.0), "x"))
    }
}
