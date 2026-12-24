package com.mekinial.karte.core

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflineRouteTest {
    private class Memory : KeyValueStore {
        val kept = HashMap<String, String>()
        override fun get(key: String) = kept[key]
        override fun put(key: String, value: String) { kept[key] = value }
        override fun remove(key: String) { kept.remove(key) }
    }

    @BeforeTest fun ownStore() { RoadCache.store = Memory(); OfflineRoute.store = Memory() }
    @AfterTest fun appsStore() { RoadCache.store = null; OfflineRoute.store = null }

    @Test
    fun theLinesRunBesideTheRoute() {
        val route = Route(SampleRoutes.sundayRun)
        val lines = OfflineRoute.lines(route.points)
        assertEquals(3, lines.size)
        assertTrue(lines[0].all { route.project(it).metersOffRoute < 1 })
        // Beside a straight stretch it's the full distance; round a bend one side is nearer.
        for (side in lines.drop(1)) assertTrue(side.zip(lines[0]).all { (a, b) -> distanceMeters(a, b) in 1150.0..1250.0 })
        assertTrue(OfflineRoute.lines(listOf(LatLng(1.3, 103.8))).isEmpty())
    }

    @Test
    fun aDayTripIsSavedInFullDetailWithinTheLimits() {
        for (path in listOf(SampleRoutes.sundayRun, SampleRoutes.eastCoast, SampleRoutes.desaru)) {
            assertEquals(OfflineRoute.FULL_ZOOM, OfflineRoute.maxZoom(path))
            assertTrue(OfflineRoute.tiles(OfflineRoute.lines(path), OfflineRoute.FULL_ZOOM) in 40..600)
        }
        // Johor Bahru to Kuala Lumpur, and to Penang.
        assertEquals(14, OfflineRoute.maxZoom(listOf(LatLng(1.46, 103.76), LatLng(3.14, 101.69))))
        assertEquals(14, OfflineRoute.maxZoom(listOf(LatLng(1.46, 103.76), LatLng(5.41, 100.33))))
        // Right across Australia: less detail, but still within the limit.
        val far = listOf(LatLng(-31.9, 115.9), LatLng(-33.9, 151.2))
        assertTrue(OfflineRoute.maxZoom(far) < 14)
        assertTrue(OfflineRoute.tiles(OfflineRoute.lines(far), OfflineRoute.maxZoom(far)) <= OfflineRoute.MAX_TILES)
    }

    @Test
    fun aSavedMapGoesAMonthAfterTheDrive() {
        val day = 24 * 60 * 60_000L
        assertFalse(OfflineRoute.isOver(100 * day, 90 * day))
        assertFalse(OfflineRoute.isOver(100 * day, 129 * day))
        assertTrue(OfflineRoute.isOver(100 * day, 131 * day))
    }

    @Test
    fun theStyleKeepsToTheSavedTiles() {
        val style = """{"version":8,"sources":{"openmaptiles":{"type":"vector","url":"https://tiles.openfreemap.org/planet"},"terrain":{"type":"raster-dem"}},"layers":[]}"""
        assertNull(OfflineRoute.pinned(style)) // nothing saved: the list as usual
        assertFalse(OfflineRoute.pin("<html>busy</html>"))
        assertFalse(OfflineRoute.pin("""{"tiles":[]}"""))
        assertFalse(OfflineRoute.isPinned)
        val tile = "https://tiles.openfreemap.org/planet/20261220_080001_pt/{z}/{x}/{y}.pbf"
        assertTrue(OfflineRoute.pin("""{"tilejson":"3.0.0","tiles":["$tile"],"maxzoom":14,"minzoom":0,"attribution":"OpenStreetMap","vector_layers":[{"id":"water"}]}"""))
        val pinned = assertNotNull(OfflineRoute.pinned(style))
        assertTrue(tile in pinned && "\"maxzoom\":14" in pinned && "OpenStreetMap" in pinned && "raster-dem" in pinned)
        assertFalse("\"url\"" in pinned || "vector_layers" in pinned)
        assertTrue(OfflineRoute.styleUrl().endsWith("karte-day.json?tiles=20261220_080001_pt"))
        assertNull(OfflineRoute.pinned("not a style"))
        OfflineRoute.unpin()
        assertNull(OfflineRoute.pinned(style))
    }

    @Test
    fun theTextsAreShort() {
        assertEquals("Map saved on this phone · 12 MB", OfflineRoute.savedText(12_300_000))
        assertEquals("Map saved on this phone · 1 MB", OfflineRoute.savedText(0))
        assertEquals("Saving the map… 43%", OfflineRoute.savingText(43, 100))
        assertEquals("Saving the map… 0%", OfflineRoute.savingText(0, 0))
        assertEquals("Saving the map… 99%", OfflineRoute.savingText(100, 100)) // 100 is "saved"
    }

    @Test
    fun theRoadIsKeptOnThePhone() {
        val points = SampleRoutes.sundayRun
        assertNull(RoadCache.load(points, 1000))
        val road = listOf(RoadSection(0.0, 500.0, 50), RoadSection(500.0, 900.0, null, motorway = true, oneWay = true, drivesOnRight = true))
        RoadCache.save(RoadFacts(points, roads = road), 1000)
        val half = assertNotNull(RoadCache.load(points, 2000))
        assertEquals(road, half.roads)
        assertNull(half.stops) // not answered yet, which isn't "none"
        assertFalse(half.complete)
        val stop = RoadStop(RoadStopKind.FUEL, "Shell", LatLng(1.31, 103.85), 700.0)
        val camera = SpeedCamera(LatLng(1.32, 103.84), 800.0, 70)
        RoadCache.save(RoadFacts(points, road, listOf(camera), listOf(stop)), 3000)
        val full = assertNotNull(RoadCache.load(points, 4000))
        assertTrue(full.complete)
        assertEquals(listOf(stop), full.stops)
        assertEquals(listOf(camera), full.cameras)
        assertNull(RoadCache.load(SampleRoutes.eastCoast, 4000))
        assertNull(RoadCache.load(points, 3000 + RoadCache.KEEP_MS + 1)) // too old
        RoadCache.forget()
        assertNull(RoadCache.load(points, 4000))
    }

    @Test
    fun onlyTheLastFewRoutesAreKept() {
        val routes = (0..7).map { listOf(LatLng(1.0 + it, 103.0), LatLng(1.5 + it, 103.0)) }
        routes.forEachIndexed { i, r -> RoadCache.save(RoadFacts(r, emptyList(), emptyList(), emptyList()), 1000L + i) }
        assertNull(RoadCache.load(routes[1], 2000))
        assertNotNull(RoadCache.load(routes[2], 2000))
        assertNotNull(RoadCache.load(routes[7], 2000))
    }
}
