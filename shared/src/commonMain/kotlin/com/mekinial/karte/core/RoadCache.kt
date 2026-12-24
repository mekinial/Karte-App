package com.mekinial.karte.core

import com.russhwolf.settings.Settings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** What's known of the road along a route: null where nobody has answered yet, empty when there's nothing. */
internal class RoadFacts(
    val points: List<LatLng>,
    val roads: List<RoadSection>? = null,
    val cameras: List<SpeedCamera>? = null,
    val stops: List<RoadStop>? = null,
    /** The places server's answer as it came, until the road is known too (which stops can be reached depends on it). */
    val places: String? = null,
) {
    val complete: Boolean get() = roads != null && cameras != null && stops != null
}

/**
 * The speed limits, cameras, petrol stations and rest stops of the last few routes, kept on this phone:
 * a convoy started with no signal still has them, and the free servers they come from aren't asked twice.
 */
internal object RoadCache {
    private const val KEY = "karte-roads"
    private const val MAX = 6
    /** New cameras and changed limits should show up; a route isn't driven twice in this time by many. */
    const val KEEP_MS = 14 * 24 * 60 * 60_000L
    private val json = Json { ignoreUnknownKeys = true }

    /** The app's plain settings, or a map in tests. */
    var store: KeyValueStore? = null
        get() = field ?: runCatching { SettingsKeyValue(Settings()) }.getOrNull()?.also { field = it }

    fun load(points: List<LatLng>, nowEpochMs: Long): RoadFacts? {
        val kept = all().firstOrNull { it.route == OfflineRoute.routeId(points) && nowEpochMs - it.savedAt in 0..KEEP_MS } ?: return null
        return RoadFacts(
            points,
            kept.roads?.map { RoadSection(it.from.toDouble(), it.to.toDouble(), it.kmh, it.fast, it.one, it.right) },
            kept.cameras?.map { SpeedCamera(LatLng(it.lat, it.lng), it.at.toDouble(), it.kmh) },
            kept.stops?.mapNotNull { s -> RoadStopKind.entries.firstOrNull { it.name == s.kind }?.let { RoadStop(it, s.name, LatLng(s.lat, s.lng), s.at.toDouble()) } },
        )
    }

    fun save(facts: RoadFacts, nowEpochMs: Long) {
        val route = OfflineRoute.routeId(facts.points)
        val entry = Kept(
            route, nowEpochMs,
            facts.roads?.map { Road(it.from.roundToInt(), it.to.roundToInt(), it.limitKmh, it.motorway, it.oneWay, it.drivesOnRight) },
            facts.cameras?.map { Camera(short(it.location.lat), short(it.location.lng), it.metersAlongRoute.roundToInt(), it.maxspeedKmh) },
            facts.stops?.map { Stop(it.kind.name, it.name, short(it.location.lat), short(it.location.lng), it.metersAlongRoute.roundToInt()) },
        )
        val next = (listOf(entry) + all().filter { it.route != route && nowEpochMs - it.savedAt < KEEP_MS }).take(MAX)
        runCatching { store?.put(KEY, json.encodeToString(Book.serializer(), Book(next))) }
    }

    fun forget() {
        runCatching { store?.remove(KEY) }
    }

    private fun all(): List<Kept> = runCatching { store?.get(KEY)?.let { json.decodeFromString(Book.serializer(), it).routes } }.getOrNull().orEmpty()

    private fun short(degrees: Double) = (degrees * 100_000).roundToLong() / 100_000.0

    @Serializable
    private class Book(val routes: List<Kept>)

    @Serializable
    private class Kept(val route: String, val savedAt: Long, val roads: List<Road>? = null, val cameras: List<Camera>? = null, val stops: List<Stop>? = null)

    @Serializable
    private class Road(val from: Int, val to: Int, val kmh: Int? = null, val fast: Boolean = false, val one: Boolean = false, val right: Boolean = false)

    @Serializable
    private class Camera(val lat: Double, val lng: Double, val at: Int, val kmh: Int? = null)

    @Serializable
    private class Stop(val kind: String, val name: String, val lat: Double, val lng: Double, val at: Int)
}
