package com.mekinial.karte.core

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A place found by name. [detail] tells it from others called the same: "Upper Thomson Road, Bishan".
 * [place]'s own name says which one too when it's one of many ("Shell, Upper Thomson Road"), as the
 * drivers coming see only that.
 */
data class FoundPlace(val title: String, val detail: String, val place: Place)

/**
 * Finds places by name for a new meet, anywhere in the world, from OpenStreetMap.
 *
 * Uses komoot's public Photon server: free, no account, but meant for occasional searches, so it's
 * asked once per tap on Search, never while typing. Before release, run your own (it's open source)
 * or use a hosted service: change [baseUrl]. Only the words typed and the rough middle of the area to
 * prefer are sent (a place already chosen for the meet, or Singapore), never the phone's location.
 */
object PlaceSearch {
    var baseUrl = "https://photon.komoot.io"

    const val HINT = "Name or address"
    const val NOTHING = "Nothing found. Try the name with its area, like \"Petronas Gelang Patah\"."
    const val FAILED = "Couldn't search. Check your connection and try again."
    const val CREDIT = "Search data © OpenStreetMap contributors"
    const val POPULAR = "Popular meeting places"
    const val MIN_LETTERS = 2

    /** A place's name is kept to this many characters. */
    private const val MAX_NAME = 80
    private const val LIMIT = 15
    private const val SHOWN = 10
    /** Kinds of place with many of the same name. */
    private val oneOfMany = setOf("fuel", "charging_station", "parking", "fast_food", "cafe", "restaurant", "convenience", "supermarket")
    private val singapore = LatLng(1.35, 103.82)

    private val client by lazy { HttpClient() }
    private val json = Json { ignoreUnknownKeys = true }

    /** Whether [query] is worth sending. */
    fun canSearch(query: String): Boolean = query.trim().length >= MIN_LETTERS

    /** Places called [query], the ones [near] first; empty when there are none, null when it couldn't be asked. */
    suspend fun find(query: String, near: LatLng?): List<FoundPlace>? {
        if (!canSearch(query)) return emptyList()
        val middle = near ?: singapore
        return try {
            withTimeoutOrNull(10_000) {
                val answer = client.get("$baseUrl/api/") {
                    parameter("q", query.trim().take(100))
                    parameter("lang", "en")
                    parameter("limit", LIMIT)
                    // About a kilometre: enough to prefer the area.
                    parameter("lat", rough(middle.lat))
                    parameter("lon", rough(middle.lng))
                }
                if (answer.status.isSuccess()) parse(answer.bodyAsText()) else null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            null
        }
    }

    /** The same for Swift: [onResult] is called on a background thread. */
    fun search(query: String, near: LatLng?, onResult: (List<FoundPlace>?) -> Unit): Watcher =
        Watcher(sharedScope.launch { onResult(find(query, near)) })

    private fun rough(degrees: Double) = (degrees * 100).toLong() / 100.0

    /** Reads Photon's answer (GeoJSON). Internal for tests. */
    internal fun parse(body: String): List<FoundPlace> =
        json.parseToJsonElement(body).jsonObject["features"]?.jsonArray.orEmpty()
            .mapNotNull { runCatching { found(it.jsonObject) }.getOrNull() }
            .distinctBy { it.title.lowercase() to it.detail.lowercase() }
            .take(SHOWN)

    private fun found(feature: JsonObject): FoundPlace? {
        val at = feature["geometry"]?.jsonObject?.get("coordinates")?.jsonArray ?: return null
        val lng = at[0].jsonPrimitive.doubleOrNull ?: return null
        val lat = at[1].jsonPrimitive.doubleOrNull ?: return null
        val about = feature["properties"]?.jsonObject ?: return null
        fun word(key: String) = about[key]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
        // Not somewhere to meet with a car.
        if (word("osm_value") in setOf("bus_stop", "construction", "platform")) return null
        val street = listOfNotNull(word("housenumber"), word("street")).takeIf { word("street") != null }?.joinToString(" ")
        val name = (word("name") ?: street ?: return null).take(MAX_NAME)
        val detail = listOfNotNull(street, word("district"), word("city"), word("state"), word("country"))
            .filter { !it.equals(name, ignoreCase = true) }.distinct().take(4).joinToString(", ")
        val area = word("street") ?: word("district") ?: word("city")
        val full = if (word("osm_value") in oneOfMany && area != null && !name.contains(area, ignoreCase = true)) "$name, $area" else name
        return FoundPlace(name, detail, Place(full.take(MAX_NAME), LatLng(lat, lng)))
    }
}
