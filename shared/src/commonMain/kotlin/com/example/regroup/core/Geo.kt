package com.example.regroup.core

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class LatLng(val lat: Double, val lng: Double)

private fun toRadians(degrees: Double): Double = degrees * PI / 180.0

/** Great-circle distance between two points, in metres. */
fun distanceMeters(a: LatLng, b: LatLng): Double {
    val earthRadius = 6_371_000.0
    val dLat = toRadians(b.lat - a.lat)
    val dLng = toRadians(b.lng - a.lng)
    val h = sin(dLat / 2).pow(2) +
        cos(toRadians(a.lat)) * cos(toRadians(b.lat)) * sin(dLng / 2).pow(2)
    return 2 * earthRadius * asin(sqrt(h))
}

/** A convoy route as a line of points. Cars are placed on it by distance travelled. */
class Route(val points: List<LatLng>) {
    init {
        require(points.size >= 2) { "A route needs at least two points" }
    }

    private val cumulative: List<Double> =
        points.zipWithNext { a, b -> distanceMeters(a, b) }.runningFold(0.0) { acc, d -> acc + d }

    val lengthMeters: Double get() = cumulative.last()

    /** The point [distance] metres along the route, clamped to the route's ends. */
    fun pointAt(distance: Double): LatLng {
        val d = distance.coerceIn(0.0, lengthMeters)
        val i = cumulative.indexOfLast { it <= d }.coerceIn(0, points.size - 2)
        val segment = cumulative[i + 1] - cumulative[i]
        val t = if (segment == 0.0) 0.0 else (d - cumulative[i]) / segment
        val a = points[i]
        val b = points[i + 1]
        return LatLng(a.lat + (b.lat - a.lat) * t, a.lng + (b.lng - a.lng) * t)
    }
}
