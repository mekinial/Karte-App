package com.example.regroup.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RoadRoutesTest {
    @Test
    fun readsTheRouteShapeAsLatLng() {
        val body = """{"code":"Ok","routes":[{"distance":23191.9,"geometry":{"type":"LineString",
            "coordinates":[[103.860888,1.28324],[103.85071,1.30474],[103.769,1.443]]}}]}"""
        val path = RoadRoutes.parse(body)!!
        assertEquals(3, path.size)
        assertEquals(LatLng(1.28324, 103.860888), path.first()) // OSRM sends lng first
        assertEquals(LatLng(1.443, 103.769), path.last())
    }

    @Test
    fun noRouteMeansStraightLines() {
        assertNull(RoadRoutes.parse("""{"code":"NoRoute","routes":[]}"""))
    }
}
