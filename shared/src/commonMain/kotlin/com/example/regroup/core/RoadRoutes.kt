package com.example.regroup.core

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Road routes for new meets, so distances and the regroup check follow the roads instead of
 * straight lines. Only the meet's places are sent (start, stops, finish), never anyone's location.
 *
 * Uses OSRM's public demo server, which is free and needs no account but is meant for development
 * (about one request a second, no guarantees). Before release, switch [baseUrl] to a hosted
 * routing service or your own OSRM. Any failure returns null and the meet keeps straight lines.
 */
object RoadRoutes {
    var baseUrl = "https://router.project-osrm.org"

    private val client by lazy { HttpClient() }
    private val json = Json { ignoreUnknownKeys = true }

    /** The driving route through [places] in order, or null if it can't be fetched. */
    suspend fun fetch(places: List<LatLng>): List<LatLng>? {
        if (places.size < 2) return null
        return try {
            val coords = places.joinToString(";") { "${it.lng},${it.lat}" }
            val body = client.get("$baseUrl/route/v1/driving/$coords?overview=simplified&geometries=geojson").bodyAsText()
            parse(body)
        } catch (e: Throwable) {
            null
        }
    }

    /** Reads the route's shape out of an OSRM response. Internal for tests. */
    internal fun parse(body: String): List<LatLng>? {
        val root = json.parseToJsonElement(body).jsonObject
        if (root["code"]?.jsonPrimitive?.content != "Ok") return null
        val coordinates = root["routes"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("geometry")?.jsonObject?.get("coordinates")?.jsonArray ?: return null
        val path = coordinates.map { point ->
            val (lng, lat) = point.jsonArray.map { it.jsonPrimitive.double }
            LatLng(lat, lng)
        }
        return path.takeIf { it.size >= 2 }
    }
}
