package com.mekinial.karte.core

import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

enum class RoadStopKind(val icon: KarteIcon, internal val word: String, val marker: MarkerKind) {
    FUEL(KarteIcon.FUEL, "Petrol", MarkerKind.ROAD_FUEL),
    REST(KarteIcon.REST, "Rest stop", MarkerKind.ROAD_REST),
}

/** A petrol station or rest stop you can turn into from the route, from OpenStreetMap. */
data class RoadStop(val kind: RoadStopKind, val name: String, val location: LatLng, val metersAlongRoute: Double)

/** One still ahead of you. */
data class RoadStopAhead(val stop: RoadStop, val metersAhead: Double) {
    /** "Shell 3.2 km": beside the kind's icon. */
    val text: String get() = "${stop.name} ${roughDistance(metersAhead)}"
    /** "Petrol: Shell 3.2 km": where there is no icon. */
    val words: String get() = "${stop.kind.word}: $text"
}

/**
 * What's mapped along a route in OpenStreetMap: speed cameras ([SpeedCameras]), petrol stations and rest
 * stops ([RoadStops]), asked for together, once per route, from the public Overpass API: free, no account.
 * Only the route's shape is sent, never anyone's location. Before release, think about a self-hosted
 * Overpass (the public one asks for modest use; see docs/LAUNCH.md).
 */
object RoadPlaces {
    var baseUrl = "https://overpass-api.de/api/interpreter"

    private val client by lazy { HttpClient() }

    /** The answer as it came, for [SpeedCameras.parse] and [RoadStops.parse]; null if it couldn't be fetched. */
    suspend fun fetch(route: Route): String? = try {
        val response = client.submitForm(baseUrl, parameters { append("data", query(route)) }) {
            header("User-Agent", "Karte (convoy app)")
        }
        if (response.status.isSuccess()) response.bodyAsText() else null
    } catch (e: Throwable) {
        null
    }

    /**
     * The Overpass query: everything in a few boxes round pieces of the route. The parsers keep what's on
     * the route. Asking for "within 150 m of this line" instead took the server 42 seconds for a route
     * that took 0.7 this way (December 2026). Internal for tests.
     */
    internal fun query(route: Route): String {
        val piece = max(PIECE_METERS, route.lengthMeters / MAX_BOXES)
        val boxes = generateSequence(0.0) { it + piece }.takeWhile { it < route.lengthMeters }.joinToString("") { from ->
            val points = route.slice(from, from + piece).ifEmpty { return@joinToString "" }
            val box = listOf(
                points.minOf { it.lat } - MARGIN_DEGREES, points.minOf { it.lng } - MARGIN_DEGREES,
                points.maxOf { it.lat } + MARGIN_DEGREES, points.maxOf { it.lng } + MARGIN_DEGREES,
            ).joinToString(",") { "${round4(it)}" }
            "node[\"highway\"=\"speed_camera\"]($box);nwr[\"amenity\"=\"fuel\"]($box);nwr[\"highway\"~\"^(services|rest_area)$\"]($box);"
        }
        return "[out:json][timeout:25];($boxes);out center tags;"
    }

    private const val PIECE_METERS = 8000.0
    private const val MAX_BOXES = 60.0
    /** About 200 m: more than the furthest anything may be from the route. */
    private const val MARGIN_DEGREES = 0.002

    private fun round4(d: Double) = (d * 10_000).roundToInt() / 10_000.0
}

/**
 * Picks the petrol stations and rest stops you can actually turn into: on your side of a dual carriageway,
 * and beside an expressway rather than on the street next to it. One that can't be told is left out:
 * sending a car that's low on fuel to a station it can't reach is worse than not naming one.
 */
object RoadStops {
    /** A station further than this from an ordinary road is on another one. */
    const val FUEL_METERS = 60.0
    /** …or from an expressway, unless it belongs to a rest stop. */
    const val EXPRESSWAY_FUEL_METERS = 70.0
    const val REST_METERS = 110.0
    /** The petrol station of a big rest stop can be this far from the road… */
    const val REST_FUEL_METERS = 150.0
    /** …and this far along it from the middle of the rest stop. */
    const val REST_LENGTH_METERS = 500.0
    /** With no idea what kind of road it is, only a station right beside it. */
    const val UNKNOWN_METERS = 30.0
    /** Two of the same closer together than this are one, mapped twice. */
    const val SAME_METERS = 150.0
    /** Closer than this there's no time to turn in. */
    const val TOO_CLOSE_METERS = 200.0
    /** How many are pinned on the map at once, so a town's stations don't bury the route. */
    const val PINS = 3

    private val json = Json { ignoreUnknownKeys = true }

    /** Reads the stops out of [RoadPlaces]' answer. [sections] says what kind of road each is on. */
    fun parse(body: String, route: Route, sections: List<RoadSection>): List<RoadStop>? {
        val elements = runCatching { json.parseToJsonElement(body).jsonObject["elements"]?.jsonArray }.getOrNull() ?: return null
        class Found(val stop: RoadStop, val off: Double, val section: RoadSection?, val onYourSide: Boolean)
        val found = elements.mapNotNull { e ->
            val o = e.jsonObject
            val tags = o["tags"]?.jsonObject ?: return@mapNotNull null
            fun tag(key: String) = tags[key]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
            val kind = when {
                tag("amenity") == "fuel" -> RoadStopKind.FUEL
                tag("highway") == "services" || tag("highway") == "rest_area" -> RoadStopKind.REST
                else -> return@mapNotNull null
            }
            if (tag("access") in setOf("private", "no") || tag("disused") == "yes") return@mapNotNull null
            // An unnamed rest area is often only a wide verge.
            val name = when (kind) {
                RoadStopKind.FUEL -> tag("brand") ?: tag("name") ?: "Petrol station"
                RoadStopKind.REST -> restName(tag("name") ?: return@mapNotNull null)
            }
            val place = o["center"]?.jsonObject ?: o
            val at = LatLng(
                place["lat"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null,
                place["lon"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null,
            )
            val on = route.project(at)
            val section = RoadSections.at(sections, on.metersAlong)
            Found(RoadStop(kind, name, at, on.metersAlong), on.metersOffRoute, section, isRightOf(route, on.metersAlong, at) == (section?.drivesOnRight ?: false))
        }
        fun reachable(f: Found): Boolean {
            val road = f.section ?: return f.off <= UNKNOWN_METERS
            if (!f.onYourSide && (road.motorway || road.oneWay)) return false
            return when {
                f.stop.kind == RoadStopKind.REST -> f.off <= REST_METERS
                !road.motorway -> f.off <= FUEL_METERS
                f.off <= EXPRESSWAY_FUEL_METERS -> true
                else -> f.off <= REST_FUEL_METERS && found.any {
                    it.stop.kind == RoadStopKind.REST && it.onYourSide && it.off <= REST_METERS &&
                        kotlin.math.abs(it.stop.metersAlongRoute - f.stop.metersAlongRoute) <= REST_LENGTH_METERS
                }
            }
        }
        val kept = ArrayList<RoadStop>()
        for (stop in found.filter(::reachable).map { it.stop }.sortedBy { it.metersAlongRoute }) {
            if (kept.none { it.kind == stop.kind && it.name == stop.name && stop.metersAlongRoute - it.metersAlongRoute < SAME_METERS }) kept += stop
        }
        return kept
    }

    private fun isRightOf(route: Route, meters: Double, at: LatLng): Boolean {
        val turn = bearingDegrees(route.pointAt(meters), at) - route.headingAt(meters)
        return sin(turn * PI / 180) > 0
    }

    private val direction = Regex("""[\s,(-]*\b(arah\s+(utara|selatan|timur|barat)|(north|south|east|west)\s?bound)\b\)?""", RegexOption.IGNORE_CASE)
    private val rAndR = Regex("""^(kawasan rehat(\s*(dan|&)\s*rawat)?|r\s?&\s?r|rest and service area)\s+""", RegexOption.IGNORE_CASE)

    /** "Kawasan Rehat Pagoh Arah Utara" as drivers say it: "R&R Pagoh". Internal for tests. */
    internal fun restName(name: String): String = name.replace(direction, "").trim().replace(rAndR, "R&R ")
}
