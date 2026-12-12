package com.example.regroup.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScenicRoutesTest {
    private val start = LatLng(1.2834, 103.8607)
    private val coast = LatLng(1.3010, 103.9120)
    private val changi = LatLng(1.3890, 103.9880)
    private val finish = LatLng(1.4200, 103.9100)

    @Test
    fun passThroughPointsKeepTheirOrderAndStopsGoWhereTheyFit() {
        // Coast road, then Changi; the stop near Changi goes between them, not first.
        val stopNearChangi = LatLng(1.3800, 103.9800)
        val places = ScenicRoutes.orderedPlaces(start, listOf(stopNearChangi), listOf(coast, changi), finish)
        assertEquals(listOf(start, coast, stopNearChangi, changi, finish), places)
    }

    @Test
    fun readsAGpxTrack() {
        val gpx = """
            <?xml version="1.0"?>
            <gpx version="1.1"><trk><name><![CDATA[Coast & hills]]></name><trkseg>
              <trkpt lat="1.2834" lon="103.8607"><ele>5</ele></trkpt>
              <trkpt lon="103.9120" lat="1.3010"/>
              <trkpt lon="103.9120" lat="1.3010"/>
              <trkpt lat='1.3890' lon='103.9880'></trkpt>
            </trkseg></trk></gpx>
        """.trimIndent()
        val route = Gpx.parse(gpx)!!
        assertEquals("Coast & hills", route.name)
        assertEquals(listOf(start, coast, changi), route.points) // the repeated point is dropped
        assertNull(Gpx.parse("<gpx><trk><trkpt lat=\"1\" lon=\"2\"/></trk></gpx>"))
        assertNull(Gpx.parse("not a gpx file"))
    }

    @Test
    fun aLongTrackIsThinnedButKeepsItsShape() {
        // 5000 points along a wiggly line.
        val points = (0 until 5000).map { i -> LatLng(1.30 + i * 0.00002, 103.80 + kotlin.math.sin(i / 300.0) * 0.01) }
        val thin = ScenicRoutes.simplify(points)
        assertTrue(thin.size <= ScenicRoutes.MAX_PATH_POINTS, "kept ${thin.size}")
        assertEquals(points.first(), thin.first())
        assertEquals(points.last(), thin.last())
        // The length barely changes, so distances and the regroup check stay right.
        val ratio = Route(thin).lengthMeters / Route(points).lengthMeters
        assertTrue(ratio > 0.995, "length ratio $ratio")
    }

    @Test
    fun aLoadedRouteGetsPassThroughPointsSoDirectionsFollowIt() {
        val path = (0..100).map { LatLng(1.30, 103.60 + it * 0.005) } // about 55 km east
        val via = ScenicRoutes.viaAlong(path)
        assertEquals(5, via.size) // about every 8 km… capped by length
        assertTrue(ScenicRoutes.viaAlong(path.take(10)).isEmpty()) // a short route needs none
        assertEquals(3, ScenicRoutes.viaAlong(path, max = 3).size)
    }

    @Test
    fun directionsGoThroughThePassThroughPointsStillAhead() {
        val path = (0..100).map { LatLng(1.30, 103.60 + it * 0.005) }
        val route = Route(path)
        val via = listOf(route.pointAt(10_000.0), route.pointAt(30_000.0))
        val stop = Place("Fuel", route.pointAt(20_000.0))
        val state = ConvoyState(
            route, listOf(Car("me", "You", 15_000.0, 60.0)), 600.0,
            myCarId = "me", stops = listOf(stop), via = via, destinationName = "End",
        )
        val points = state.navigationPoints
        assertEquals(listOf(false, true, false), points.map { it.passThrough }) // fuel, the 30 km point, the finish
        assertTrue(state.isScenic)
        assertTrue(state.googleMapsUrl.contains("waypoints="))
    }

    @Test
    fun googleGetsTheStopsAndAnEvenSpreadOfPassThroughPoints() {
        val points = (1..12).map { NavPoint(LatLng(1.0, 103.0 + it * 0.01), passThrough = it != 6) }
        val kept = Handoff.fitWaypoints(points, 4)
        assertEquals(4, kept.size)
        assertTrue(LatLng(1.0, 103.06) in kept) // the one real stop is never dropped
    }

    @Test
    fun aMeetSavesItsPassThroughPoints() {
        val draft = MeetDraft(
            "Coast run", Long.MAX_VALUE / 2, Place("A", start), Place("B", finish),
            stops = emptyList(), maxCars = 5, notes = "", via = listOf(coast, changi),
        )
        assertTrue(draft.problems(0).isEmpty())
        val tooMany = draft.copy(via = List(11) { coast })
        assertTrue(tooMany.problems(0).any { "pass-through" in it })
        // Without a road route yet, the straight-line route still bends through them.
        val meet = Meet("m", "Coast run", "Me", 0, Place("A", start), emptyList(), Place("B", finish), 5, via = listOf(coast, changi))
        assertEquals(listOf(start, coast, changi, finish), meet.route.points)
    }

    @Test
    fun theEditorSaysWhatTheRouteIs() {
        val draft = MeetDraft("", 0, Place("A", start), Place("B", finish), emptyList(), 5, "")
        assertEquals("Finding the road…", RouteShaping.summary(draft, null, fetching = true))
        assertTrue(RouteShaping.summary(draft, listOf(start, finish), fetching = false).startsWith("Fastest way"))
        val scenic = draft.copy(via = listOf(coast))
        assertTrue(RouteShaping.summary(scenic, listOf(start, coast, finish), false).startsWith("Scenic route through 1 point,"))
        assertEquals(9, RouteShaping.room(scenic))
        val loaded = draft.copy(loadedRoute = GpxRoute("Coast", listOf(changi, finish)))
        assertTrue(RouteShaping.startWarning(loaded)!!.startsWith("The loaded route starts"))
        assertNull(RouteShaping.startWarning(draft.copy(loadedRoute = GpxRoute("Near", listOf(start, finish)))))
    }
}
