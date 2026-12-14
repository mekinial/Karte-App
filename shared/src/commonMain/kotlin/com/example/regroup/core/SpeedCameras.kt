package com.example.regroup.core

import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.max
import kotlin.math.roundToInt

/** A fixed speed camera on the route, from OpenStreetMap. [maxspeedKmh] is the limit it checks, when known. */
data class SpeedCamera(val location: LatLng, val metersAlongRoute: Double, val maxspeedKmh: Int?)

/** What the screens show about the next camera ahead of you. */
data class CameraAhead(val camera: SpeedCamera, val metersAhead: Double) {
    /** "📷 Speed camera 400 m ahead · 90 km/h" */
    val text: String
        get() {
            val where = if (metersAhead < 50) "just ahead" else "${formatDistance(rounded)} ahead"
            val limit = camera.maxspeedKmh?.let { " · $it km/h" }.orEmpty()
            return "📷 Speed camera $where$limit"
        }

    private val rounded: Double get() = if (metersAhead < 1000) (metersAhead / 50).toInt() * 50.0 else metersAhead
}

/**
 * Fixed speed cameras along a route, from OpenStreetMap (nodes tagged highway=speed_camera), asked
 * once per route from the public Overpass API: free, no account. Only the route's shape is sent,
 * never anyone's location. Any failure leaves the route without cameras.
 *
 * OpenStreetMap is mapped by volunteers, so a camera may be missing or gone; mobile cameras aren't
 * in it. Cameras often come in pairs, one for each side of a dual carriageway, so only cameras
 * within [ON_ROUTE_METERS] of the route are kept and cameras close together count as one. Before
 * release, think about a self-hosted Overpass (the public one asks for modest use; see docs/LAUNCH.md).
 */
object SpeedCameras {
    var baseUrl = "https://overpass-api.de/api/interpreter"

    /** A camera further than this from the route is on another road (or the other carriageway). */
    const val ON_ROUTE_METERS = 25.0
    /** Cameras closer together than this along the route are shown as one. */
    const val SAME_CAMERA_METERS = 150.0
    /** Tell you about a camera this far ahead, or more at speed: see [warnMeters]. */
    const val WARN_METERS = 800.0
    /** …or what you'd cover in this long at your speed, if that's further. */
    const val WARN_SECONDS = 25.0

    /** How far ahead to tell you about a camera when you're doing [speedKmh]: 800 m, about 1.4 km at 200 km/h. */
    fun warnMeters(speedKmh: Double): Double = max(WARN_METERS, speedKmh / 3.6 * WARN_SECONDS)

    private val client by lazy { HttpClient() }
    private val json = Json { ignoreUnknownKeys = true }

    /** The cameras on [route], in route order, or null if they couldn't be fetched. */
    suspend fun fetch(route: Route): List<SpeedCamera>? = try {
        val response = client.submitForm(baseUrl, parameters { append("data", query(route)) }) {
            header("User-Agent", "Karte (convoy app)")
        }
        if (response.status.isSuccess()) parse(response.bodyAsText(), route) else null
    } catch (e: Throwable) {
        null
    }

    /**
     * The Overpass query: speed cameras within [ON_ROUTE_METERS] of the route, which is sent as a
     * line through points every 100 m or so (at most 1500 points). Internal for tests.
     */
    internal fun query(route: Route): String {
        val step = max(100.0, route.lengthMeters / 1500)
        val along = generateSequence(0.0) { it + step }.takeWhile { it < route.lengthMeters }.toList() + route.lengthMeters
        val line = along.joinToString(",") { m -> route.pointAt(m).let { "${round6(it.lat)},${round6(it.lng)}" } }
        return "[out:json][timeout:25];node[\"highway\"=\"speed_camera\"](around:${ON_ROUTE_METERS.roundToInt()},$line);out;"
    }

    /** Reads cameras out of an Overpass answer, placed on [route]. Internal for tests. */
    internal fun parse(body: String, route: Route): List<SpeedCamera>? {
        val elements = runCatching { json.parseToJsonElement(body).jsonObject["elements"]?.jsonArray }.getOrNull() ?: return null
        val found = elements.mapNotNull { e ->
            val o = e.jsonObject
            val lat = o["lat"]?.jsonPrimitive?.double ?: return@mapNotNull null
            val lng = o["lon"]?.jsonPrimitive?.double ?: return@mapNotNull null
            val at = LatLng(lat, lng)
            val onRoute = route.project(at)
            if (onRoute.metersOffRoute > ON_ROUTE_METERS + 5) return@mapNotNull null
            val limit = o["tags"]?.jsonObject?.get("maxspeed")?.jsonPrimitive?.content?.let(::kmh)
            SpeedCamera(at, onRoute.metersAlong, limit)
        }.sortedBy { it.metersAlongRoute }
        // One camera per spot: a pair (one per carriageway) or a camera mapped twice.
        val merged = ArrayList<SpeedCamera>()
        for (c in found) {
            val last = merged.lastOrNull()
            if (last != null && c.metersAlongRoute - last.metersAlongRoute < SAME_CAMERA_METERS) {
                if (last.maxspeedKmh == null && c.maxspeedKmh != null) merged[merged.size - 1] = last.copy(maxspeedKmh = c.maxspeedKmh)
            } else {
                merged += c
            }
        }
        return merged
    }

    /** "90", "90 km/h" or "55 mph" as km/h; null for anything else ("signals", "none"). */
    internal fun kmh(maxspeed: String): Int? {
        val t = maxspeed.trim().lowercase()
        val n = t.takeWhile { it.isDigit() }.toIntOrNull() ?: return null
        return if (t.endsWith("mph")) (n * 1.609344).roundToInt() else n
    }

    private fun round6(d: Double) = (d * 1_000_000).roundToInt() / 1_000_000.0
}
