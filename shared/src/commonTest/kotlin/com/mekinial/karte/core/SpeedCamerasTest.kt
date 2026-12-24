package com.mekinial.karte.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpeedCamerasTest {
    private val route = Route(SampleMeets.sundayRunPath)

    private fun node(at: LatLng, maxspeed: String? = null) =
        """{"type":"node","id":1,"lat":${at.lat},"lon":${at.lng},"tags":{"highway":"speed_camera"${maxspeed?.let { ",\"maxspeed\":\"$it\"" }.orEmpty()}}}"""

    private fun answer(vararg nodes: String) = """{"version":0.6,"elements":[${nodes.joinToString(",")}]}"""

    @Test
    fun camerasArePlacedOnTheRouteInOrder() {
        val cams = SpeedCameras.parse(answer(node(route.pointAt(5000.0), "70"), node(route.pointAt(2000.0), "90")), route)!!
        assertEquals(listOf(90, 70), cams.map { it.maxspeedKmh })
        assertTrue(kotlin.math.abs(cams[0].metersAlongRoute - 2000.0) < 5)
    }

    @Test
    fun aPairOfCamerasIsOneAndOtherRoadsAreLeftOut() {
        val p = route.pointAt(3000.0)
        val twin = LatLng(p.lat + 0.0001, p.lng) // about 11 m away: the other carriageway
        val farAway = LatLng(p.lat + 0.01, p.lng) // about 1.1 km away: another road
        val cams = SpeedCameras.parse(answer(node(p), node(twin, "90"), node(farAway, "50")), route)!!
        assertEquals(1, cams.size)
        assertEquals(90, cams[0].maxspeedKmh) // the limit from whichever of the pair has it
    }

    @Test
    fun limitsAreReadInKmh() {
        assertEquals(90, SpeedCameras.kmh("90"))
        assertEquals(80, SpeedCameras.kmh("80 km/h"))
        assertEquals(89, SpeedCameras.kmh("55 mph"))
        assertNull(SpeedCameras.kmh("signals"))
    }

    @Test
    fun aBadAnswerIsNoCameras() {
        assertNull(SpeedCameras.parse("<html>busy</html>", route))
        assertEquals(emptyList(), SpeedCameras.parse(answer(), route))
    }

    @Test
    fun theQueryFollowsTheRoute() {
        val q = RoadPlaces.query(route)
        assertTrue(q.startsWith("[out:json]"))
        // Every point of the route is inside one of the boxes asked for.
        val boxes = Regex("speed_camera\"\\]\\(([^)]*)\\)").findAll(q).map { m -> m.groupValues[1].split(",").map(String::toDouble) }.toList()
        assertTrue(boxes.isNotEmpty() && route.points.all { p -> boxes.any { (s, w, n, e) -> p.lat in s..n && p.lng in w..e } })
    }

    @Test
    fun theNextCameraAheadIsShown() {
        val cams = listOf(SpeedCamera(route.pointAt(1500.0), 1500.0, 90), SpeedCamera(route.pointAt(4000.0), 4000.0, null))
        fun state(me: Double, kmh: Double) = ConvoyState(route, listOf(Car("me", "You", me, kmh)), 600.0, myCarId = "me", cameras = cams)
        assertEquals("📷 Speed camera 500 m ahead · 90 km/h", state(1000.0, 70.0).cameraAhead?.text)
        assertNull(state(500.0, 70.0).cameraAhead) // 1 km off at 70 km/h: not yet
        assertEquals("📷 Speed camera 1.0 km ahead · 90 km/h", state(500.0, 200.0).cameraAhead?.text) // sooner at 200 km/h
        assertEquals("📷 Speed camera 600 m ahead", state(3400.0, 70.0).cameraAhead?.text) // the first is behind; no limit known
        assertTrue(state(1000.0, 70.0).mapMarkers.any { it.kind == MarkerKind.SPEED_CAMERA && it.name == "Speed camera, 90 km/h" })
    }
}
