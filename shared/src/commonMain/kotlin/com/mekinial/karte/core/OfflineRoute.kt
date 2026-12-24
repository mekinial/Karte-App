package com.mekinial.karte.core

import com.russhwolf.settings.Settings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.tan

/**
 * The map along a meet's route, saved on the phone for where there's no signal. The phones' map library
 * does the download (Android OfflineMaps.kt, iPhone OfflineMaps.swift); what to save, how much and what
 * to say about it is decided here.
 *
 * OpenFreeMap's terms allow it when the driver starts each download and it stays within [MAX_TILES] and
 * [MAX_BYTES] (https://openfreemap.org/tos/, read December 2026). So never start one by itself.
 */
object OfflineRoute {
    const val MAX_TILES = 3000
    const val MAX_BYTES = 50_000_000L
    /** The most detail the map data has; closer in, the phone enlarges it. */
    const val FULL_ZOOM = 14
    /** How far either side of the route is saved too: enough to fill the screen while driving, and for a wrong turn. */
    const val SIDE_METERS = 1200.0
    /** The hills are one more, coarser set of tiles: no closer than this. */
    private const val HILLS_ZOOM = 12

    /**
     * Where the map's tiles are listed. OpenFreeMap puts the week's version in every tile's address, and a
     * saved tile is found by its address. So while a map is saved, the version it was saved with is written
     * into the style itself ([pin], [pinned]): otherwise the next week's list would send the phone looking
     * for tiles it hasn't got. The server goes on answering old versions, with this week's data.
     */
    const val TILE_LIST_URL = "https://tiles.openfreemap.org/planet"

    /** Our own style under an address the map library can save it by; the app hands it the copy it was built with. */
    fun styleUrl(): String = "https://raw.githubusercontent.com/mekinial/Karte-App/master/app/src/main/assets/map/karte-day.json?tiles=" + version()

    /** How long the map library may keep that copy; it's only needed while the map is saved. */
    const val KEEP_STYLE_MS = 90 * 24 * 60 * 60_000L

    /** Keeps to the tiles in [tileList] (what [TILE_LIST_URL] answered) from now on; false when it isn't one. */
    fun pin(tileList: String): Boolean {
        val list = runCatching { json.parseToJsonElement(tileList).jsonObject }.getOrNull() ?: return false
        val tiles = list["tiles"] as? JsonArray ?: return false
        if (tiles.isEmpty()) return false
        val source = buildJsonObject {
            put("type", "vector")
            for (key in listOf("tiles", "minzoom", "maxzoom", "attribution")) list[key]?.let { put(key, it) }
        }
        return runCatching { store?.put(KEY, source.toString()) }.isSuccess && isPinned
    }

    val isPinned: Boolean get() = source() != null

    /** When no map is saved any more. */
    fun unpin() {
        runCatching { store?.remove(KEY) }
    }

    /** [style] (one of Karte's, as JSON) with the pinned tiles; null when none are, or it isn't a style. */
    fun pinned(style: String): String? {
        val source = source() ?: return null
        val all = runCatching { json.parseToJsonElement(style).jsonObject }.getOrNull() ?: return null
        val sources = all["sources"] as? JsonObject ?: return null
        if (TILES_SOURCE !in sources) return null
        return JsonObject(all + ("sources" to JsonObject(sources + (TILES_SOURCE to source)))).toString()
    }

    private fun source(): JsonObject? = runCatching { store?.get(KEY)?.let { json.parseToJsonElement(it).jsonObject } }.getOrNull()

    private fun version(): String =
        source()?.get("tiles")?.jsonArray?.firstOrNull()?.jsonPrimitive?.content?.substringAfter("/planet/", "")?.substringBefore('/').orEmpty()

    /** The app's plain settings, or a map in tests. */
    internal var store: KeyValueStore? = null
        get() = field ?: runCatching { SettingsKeyValue(Settings()) }.getOrNull()?.also { field = it }

    private val json = Json { ignoreUnknownKeys = true }
    private const val KEY = "karte-offline-tiles"
    private const val TILES_SOURCE = "openmaptiles"

    /** The lines whose tiles are saved: along the route, and beside it on both sides. */
    fun lines(points: List<LatLng>): List<List<LatLng>> {
        if (points.size < 2) return emptyList()
        val route = Route(points)
        val at = generateSequence(0.0) { it + STEP_METERS }.takeWhile { it < route.lengthMeters }.toList() + route.lengthMeters
        val spots = at.map(route::pointAt)
        fun beside(side: Double) = spots.indices.map { i ->
            val a = spots[max(0, i - 1)]
            val b = spots[minOf(spots.lastIndex, i + 1)]
            val perLng = METERS_PER_DEGREE * cos(spots[i].lat * PI / 180)
            val east = (b.lng - a.lng) * perLng
            val north = (b.lat - a.lat) * METERS_PER_DEGREE
            val length = hypot(east, north).takeIf { it > 1 } ?: return@map spots[i]
            LatLng(spots[i].lat - east / length * side / METERS_PER_DEGREE, spots[i].lng + north / length * side / perLng)
        }
        return listOf(spots, beside(SIDE_METERS), beside(-SIDE_METERS))
    }

    /** How close in the map can be saved within the limit: [FULL_ZOOM] up to several hundred kilometres. */
    fun maxZoom(points: List<LatLng>): Int {
        val lines = lines(points)
        return (FULL_ZOOM downTo 8).firstOrNull { tiles(lines, it) <= MAX_TILES } ?: 8
    }

    /** How many tiles saving [lines] to [maxZoom] takes, the hills' included. */
    internal fun tiles(lines: List<List<LatLng>>, maxZoom: Int): Int {
        fun count(zoom: Int): Int {
            val n = 1 shl zoom
            val found = HashSet<Long>()
            for (line in lines) for (p in line) {
                val x = floor((p.lng + 180) / 360 * n).toLong()
                val y = floor((1 - asinh(tan(p.lat * PI / 180)) / PI) / 2 * n).toLong()
                found.add(x * n + y)
            }
            return found.size
        }
        val each = (0..maxZoom).map(::count)
        return each.sum() + each.take(HILLS_ZOOM + 1).sum()
    }

    /** Tells one route from another, the same in every run of the app: an organiser may change a meet's route. */
    fun routeId(points: List<LatLng>): String {
        var hash = 17L
        for (p in points) hash = (hash * 31 + (p.lat * 10_000).roundToLong()) * 31 + (p.lng * 10_000).roundToLong()
        return "${points.size}:$hash"
    }

    /** Whether a map saved for a meet that was to start then can go; a month, in case the meet was put off. */
    fun isOver(startsAtEpochMs: Long, nowEpochMs: Long): Boolean = nowEpochMs - startsAtEpochMs > 30 * 24 * 60 * 60_000L

    /** "Map saved on this phone · 12 MB" */
    fun savedText(bytes: Long): String = "Map saved on this phone · ${max(1, (bytes / 1_000_000.0).roundToInt())} MB"

    /** "Saving the map… 43%" */
    fun savingText(done: Long, needed: Long): String =
        "Saving the map… " + (if (needed <= 0) 0 else (100 * done / needed).coerceIn(0, 99)) + "%"

    const val SAVE_LABEL = "Save map for offline"
    /** The organiser changed the route after it was saved. */
    const val SAVE_AGAIN_LABEL = "Route changed: save the map again"
    const val SAVE_HINT = "For where there's no signal. Up to 50 MB; best on Wi-Fi."
    const val FAILED_TEXT = "The map couldn't be saved. Check your connection and try again."

    private const val STEP_METERS = 300.0
    private const val METERS_PER_DEGREE = 111_320.0
}
