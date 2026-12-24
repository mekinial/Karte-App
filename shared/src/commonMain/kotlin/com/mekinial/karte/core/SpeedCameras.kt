package com.mekinial.karte.core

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
 * Fixed speed cameras along a route, from OpenStreetMap (nodes tagged highway=speed_camera),
 * asked for with the petrol stations (see [RoadPlaces]). Any failure leaves the route without cameras.
 *
 * OpenStreetMap is mapped by volunteers, so a camera may be missing or gone; mobile cameras aren't
 * in it. Cameras often come in pairs, one for each side of a dual carriageway, so only cameras
 * within [ON_ROUTE_METERS] of the route are kept and cameras close together count as one.
 */
object SpeedCameras {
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

    private val json = Json { ignoreUnknownKeys = true }

    /** The cameras in [RoadPlaces]' answer, in route order; null if it can't be read. */
    fun parse(body: String, route: Route): List<SpeedCamera>? {
        val elements = runCatching { json.parseToJsonElement(body).jsonObject["elements"]?.jsonArray }.getOrNull() ?: return null
        val found = elements.mapNotNull { e ->
            val o = e.jsonObject
            if (o["tags"]?.jsonObject?.get("highway")?.jsonPrimitive?.content != "speed_camera") return@mapNotNull null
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
}
