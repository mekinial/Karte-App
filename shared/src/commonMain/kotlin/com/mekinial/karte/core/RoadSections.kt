package com.mekinial.karte.core

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** A stretch of the route, [from] to [to] metres along it, on one kind of road. [limitKmh] is null when nobody has mapped it. */
data class RoadSection(
    val from: Double,
    val to: Double,
    val limitKmh: Int?,
    /** An expressway: you can only turn off where there's a way off. */
    val motorway: Boolean = false,
    /** One way, as each side of a dual carriageway is: what's across the road can't be reached. */
    val oneWay: Boolean = false,
    val drivesOnRight: Boolean = false,
)

/** The round sign over the map: the limit where you are, and how fast you're going. */
data class SpeedSign(val limitKmh: Int, val speedKmh: Int) {
    /** A little over isn't: the GPS and the mapped limit are only so exact, and a sign that flickers is no help. */
    val isOver: Boolean get() = speedKmh > limitKmh + OVER_KMH

    /** For screen readers. */
    val spoken: String get() = "Speed limit $limitKmh. You're doing $speedKmh" + if (isOver) ", over the limit" else ""

    companion object {
        const val OVER_KMH = 2
    }
}

/** Your latest GPS position, on this phone only: how far off the route, how fast, and when (this phone's clock). */
data class MyFix(val metersOffRoute: Double, val speedKmh: Double?, val atEpochMs: Long)

/**
 * The speed limits (and what kind of road it is) along a route, from OpenStreetMap, asked once per
 * route from the same free Valhalla server as the directions. It follows the route road by road, so
 * a street beside or above an expressway isn't mistaken for it. Only the route's shape is sent, never
 * anyone's location. Any failure leaves the route without limits, and so does a road nobody has mapped
 * the limit of: a wrong limit would be worse than none.
 */
object RoadSections {
    var baseUrl = "https://valhalla1.openstreetmap.de/trace_attributes"

    /** The server takes 200 km at a time. */
    const val PART_METERS = 100_000.0
    /** Further than this from the route you're on another road, whose limit isn't known. */
    const val ON_ROAD_METERS = 40.0
    /** A gap in the mapping this short, with the same limit either side, is filled in. */
    const val FILL_METERS = 300.0
    /** A stretch this short that differs from the same limit either side is a mapping slip, or gone before you've read it. */
    const val BLIP_METERS = 100.0

    private val client by lazy { HttpClient { install(HttpTimeout) { requestTimeoutMillis = 30_000 } } }
    private val json = Json { ignoreUnknownKeys = true }

    /** The roads along [route], in order. Null when none of it could be fetched. */
    suspend fun fetch(route: Route): List<RoadSection>? {
        val parts = ceil(route.lengthMeters / PART_METERS).toInt().coerceAtLeast(1)
        val length = route.lengthMeters / parts
        val found = (0 until parts).map { i ->
            try {
                val response = client.post(baseUrl) {
                    header("User-Agent", "Karte (convoy app)")
                    setBody(TextContent(request(route.slice(i * length, (i + 1) * length)), ContentType.Application.Json))
                }
                if (response.status.isSuccess()) parse(response.bodyAsText(), route, i * length, (i + 1) * length) else null
            } catch (e: Throwable) {
                null
            }
        }
        return if (found.all { it == null }) null else tidy(found.flatMap { it.orEmpty() })
    }

    internal fun request(line: List<LatLng>): String = buildJsonObject {
        put("encoded_polyline", encodePolyline(line))
        put("costing", "auto")
        put("shape_match", "map_snap")
        put("units", "kilometers")
        putJsonObject("filters") {
            put("action", "include")
            putJsonArray("attributes") {
                listOf("speed_limit", "length", "road_class", "traversability", "drive_on_right", "begin_shape_index").forEach { add("edge.$it") }
                add("shape")
            }
        }
    }.toString()

    /**
     * Reads the answer for the part of [route] from [from] to [to] metres. Null when it doesn't cover
     * that part closely: then it was matched to other roads, and its limits would be theirs.
     */
    internal fun parse(body: String, route: Route, from: Double, to: Double): List<RoadSection>? = runCatching {
        val root = json.parseToJsonElement(body).jsonObject
        val shape = decodePolyline(root["shape"]!!.jsonPrimitive.content)
        val edges = root["edges"]!!.jsonArray.map { it.jsonObject }
        val total = edges.sumOf { it["length"]?.jsonPrimitive?.doubleOrNull ?: 0.0 } * 1000
        if (total <= 0 || abs(total - (to - from)) > (to - from) * 0.05 + 100) return null

        class Run(val section: RoadSection, val index: Int, val at: Double)
        val runs = ArrayList<Run>()
        var driven = 0.0
        for (e in edges) {
            val section = RoadSection(
                0.0, 0.0,
                // "unlimited" and a missing limit are both no number.
                limitKmh = e["speed_limit"]?.jsonPrimitive?.intOrNull?.takeIf { it in 5..200 },
                motorway = e["road_class"]?.jsonPrimitive?.contentOrNull == "motorway",
                oneWay = e["traversability"]?.jsonPrimitive?.contentOrNull.let { it == "forward" || it == "backward" },
                drivesOnRight = e["drive_on_right"]?.jsonPrimitive?.booleanOrNull ?: false,
            )
            if (runs.lastOrNull()?.section != section) runs += Run(section, e["begin_shape_index"]?.jsonPrimitive?.intOrNull ?: 0, driven)
            driven += (e["length"]?.jsonPrimitive?.doubleOrNull ?: 0.0) * 1000
        }
        // Each change is put where it is on the route; its distance so far keeps it on the right leg of a loop.
        val starts = runs.map { run ->
            val expected = from + run.at / total * (to - from)
            if (run.at == 0.0) return@map from
            val placed = shape.getOrNull(run.index)?.let { route.projectNear(it, expected) }
            placed?.takeIf { it.metersOffRoute <= ON_ROAD_METERS && abs(it.metersAlong - expected) < 500 }?.metersAlong ?: expected
        }
        var last = from
        runs.mapIndexedNotNull { i, run ->
            val start = maxOf(last, starts[i])
            val end = (starts.getOrNull(i + 1) ?: to).coerceIn(start, to)
            last = end
            run.section.copy(from = start, to = end).takeIf { end > start }
        }
    }.getOrNull()

    /** Fills short gaps and drops blips, so the sign doesn't come and go. Internal for tests. */
    internal fun tidy(sections: List<RoadSection>): List<RoadSection> {
        val out = sections.toMutableList()
        var i = 1
        while (i < out.size - 1) {
            // The next stretch with another limit: a gap may be several sections long.
            val before = out[i - 1].limitKmh
            var end = i
            while (end < out.size && out[end].limitKmh != before) end++
            val gap = out.subList(i, end)
            val length = gap.sumOf { it.to - it.from }
            val short = length <= if (gap.all { it.limitKmh == null }) FILL_METERS else BLIP_METERS
            if (before != null && gap.isNotEmpty() && end < out.size && short) {
                for (j in i until end) out[j] = out[j].copy(limitKmh = before)
                i = end
            }
            i++
        }
        return out
    }

    /** The section [meters] along the route is in, or null. */
    fun at(sections: List<RoadSection>, meters: Double): RoadSection? {
        val found = sections.binarySearch { if (it.to <= meters) -1 else if (it.from > meters) 1 else 0 }
        return sections.getOrNull(found)
    }
}

/** The opposite of [decodePolyline], with six decimals. */
internal fun encodePolyline(points: List<LatLng>): String = buildString {
    fun value(v: Long) {
        var rest = if (v < 0) (v shl 1).inv() else v shl 1
        while (rest >= 0x20) {
            append((((rest and 0x1f) or 0x20) + 63).toInt().toChar())
            rest = rest shr 5
        }
        append((rest + 63).toInt().toChar())
    }
    var lat = 0L
    var lng = 0L
    for (p in points) {
        val nextLat = (p.lat * 1_000_000).roundToInt().toLong()
        val nextLng = (p.lng * 1_000_000).roundToInt().toLong()
        value(nextLat - lat)
        value(nextLng - lng)
        lat = nextLat
        lng = nextLng
    }
}
