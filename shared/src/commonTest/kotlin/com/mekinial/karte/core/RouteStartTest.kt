package com.mekinial.karte.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RouteStartTest {
    private val line = listOf(LatLng(1.3000, 103.8000), LatLng(1.3000, 103.8200))

    @Test
    fun inACarParkItSaysHowFarTheRouteIsAndAsksForNoNewOne() {
        val start = RouteStart().apply { begin() }
        assertFalse(start.wantsNewRoute())
        assertEquals(111.0, start.metersToStart(line, LatLng(1.3010, 103.8010))!!, 2.0)
        start.metersToStart(line, LatLng(1.3011, 103.8012))
        assertFalse(start.wantsNewRoute(), "only the GPS moving about")
    }

    @Test
    fun leavingByAnotherExitAsksOnceForANewRoute() {
        val start = RouteStart().apply { begin() }
        start.metersToStart(line, LatLng(1.3010, 103.8010))
        start.metersToStart(line, LatLng(1.3025, 103.8010))
        assertTrue(start.wantsNewRoute())
        assertFalse(start.wantsNewRoute())
    }

    @Test
    fun onceOnTheRouteLeavingItIsOffRoute() {
        val start = RouteStart().apply { begin() }
        start.onRoute(line, LatLng(1.3010, 103.8010)) // the first update, still in the car park
        assertTrue(start.metersToStart(line, LatLng(1.3010, 103.8010)) != null)
        start.onRoute(line, LatLng(1.3002, 103.8010))
        assertNull(start.metersToStart(line, LatLng(1.3010, 103.8010)))
        assertTrue(start.wantsNewRoute())
        start.begin()
        assertFalse(start.wantsNewRoute())
    }
}
