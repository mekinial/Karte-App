package com.mekinial.karte.core

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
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

/** Compass direction from [a] to [b], in degrees (0 = north, 90 = east). */
fun bearingDegrees(a: LatLng, b: LatLng): Double {
    if (a == b) return 0.0
    val lat1 = toRadians(a.lat)
    val lat2 = toRadians(b.lat)
    val dLng = toRadians(b.lng - a.lng)
    val y = sin(dLng) * cos(lat2)
    val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLng)
    return (atan2(y, x) * 180.0 / PI + 360.0) % 360.0
}

/** Where a position sits on a route: how far along it, and how far off to the side. */
data class RoutePosition(val metersAlong: Double, val metersOffRoute: Double)

/** A corner on a route, from [startMeters] to [endMeters] along it; [hairpin] when it nearly turns back on itself. */
data class Bend(val startMeters: Double, val endMeters: Double, val hairpin: Boolean)

/** How far kerbs run on before and after each corner, in metres, so the whole bend reads at a glance. */
const val KERB_RUN = 25.0

/** A convoy route as a line of points. Cars are placed on it by distance travelled. */
class Route(val points: List<LatLng>) {
    init {
        require(points.size >= 2) { "A route needs at least two points" }
    }

    private val cumulative: List<Double> =
        points.zipWithNext { a, b -> distanceMeters(a, b) }.runningFold(0.0) { acc, d -> acc + d }

    val lengthMeters: Double get() = cumulative.last()

    val start: LatLng get() = points.first()
    val end: LatLng get() = points.last()

    /** The point [distance] metres along the route, clamped to the route's ends. */
    fun pointAt(distance: Double): LatLng {
        val d = distance.coerceIn(0.0, lengthMeters)
        // A binary search: the maps call this for every car on every frame.
        val found = cumulative.binarySearch(d)
        val i = (if (found >= 0) found else -found - 2).coerceIn(0, points.size - 2)
        val segment = cumulative[i + 1] - cumulative[i]
        val t = if (segment == 0.0) 0.0 else (d - cumulative[i]) / segment
        val a = points[i]
        val b = points[i + 1]
        return LatLng(a.lat + (b.lat - a.lat) * t, a.lng + (b.lng - a.lng) * t)
    }

    /**
     * The part of the route between [from] and [to] metres along it, with the cut ends placed
     * exactly. Empty when the part is shorter than a metre, so the maps can skip it.
     */
    fun slice(from: Double, to: Double): List<LatLng> {
        val a = from.coerceIn(0.0, lengthMeters)
        val b = to.coerceIn(0.0, lengthMeters)
        if (b - a < 1.0) return emptyList()
        // Binary searches: the maps cut three lines out of the route on every frame, and one for every corner.
        val first = firstIndex { cumulative[it] > a }
        val end = firstIndex { cumulative[it] >= b }
        val line = ArrayList<LatLng>((end - first).coerceAtLeast(0) + 2)
        line.add(pointAt(a))
        for (i in first until end) line.add(points[i])
        line.add(pointAt(b))
        return line
    }

    /** The first point for which [passed] is true (it stays true after that); the number of points when none is. */
    private inline fun firstIndex(passed: (Int) -> Boolean): Int {
        var low = 0
        var high = points.size
        while (low < high) {
            val middle = (low + high) / 2
            if (passed(middle)) high = middle else low = middle + 1
        }
        return low
    }

    /**
     * The corners on the route, found once: places where the road turns at least 45 degrees within
     * about 60 metres (a proper bend, not a gentle sweep). The maps draw kerbs on them, so a driver
     * sees at a glance where the road gets twisty.
     */
    val bends: List<Bend> by lazy { findBends() }

    /** Each corner as a line, for drawing kerbs on a map of the whole route. */
    val bendLines: List<List<LatLng>> get() = bends.map { slice(it.startMeters - KERB_RUN, it.endMeters + KERB_RUN) }.filter { it.size >= 2 }

    private fun findBends(): List<Bend> {
        val step = 10.0
        val reach = 3 // samples either side: 30 metres
        // The route every [step] metres, in one walk along it.
        val samples = ArrayList<LatLng>()
        var leg = 0
        var d = 0.0
        while (d <= lengthMeters) {
            while (leg < points.size - 2 && cumulative[leg + 1] < d) leg++
            val span = cumulative[leg + 1] - cumulative[leg]
            val t = if (span == 0.0) 0.0 else ((d - cumulative[leg]) / span).coerceIn(0.0, 1.0)
            val a = points[leg]
            val b = points[leg + 1]
            samples += LatLng(a.lat + (b.lat - a.lat) * t, a.lng + (b.lng - a.lng) * t)
            d += step
        }
        val found = ArrayList<Bend>()
        for (i in reach until samples.size - reach) {
            val before = bearingDegrees(samples[i - reach], samples[i])
            val after = bearingDegrees(samples[i], samples[i + reach])
            val turn = kotlin.math.abs(((after - before + 540.0) % 360.0) - 180.0)
            if (turn < 45.0) continue
            val from = (i - reach / 2.0) * step
            val to = (i + reach / 2.0) * step
            val hairpin = turn >= 100.0
            val last = found.lastOrNull()
            if (last != null && from - last.endMeters <= 20.0) {
                found[found.size - 1] = Bend(last.startMeters, to, last.hairpin || hairpin)
            } else {
                found += Bend(from, to, hairpin)
            }
        }
        return found
    }

    /** The compass direction the route runs at [distance] metres along it, in degrees (0 = north). */
    fun headingAt(distance: Double): Double {
        val d = distance.coerceIn(0.0, lengthMeters)
        // Look a little either side, so a car on a corner points along the road, not off it.
        return bearingDegrees(pointAt(d - 15), pointAt(d + 15))
    }

    /**
     * Snaps a GPS position onto the route: the nearest point on any leg.
     * Uses a flat-earth approximation per leg, which is accurate over a few kilometres.
     */
    fun project(position: LatLng): RoutePosition = projectNear(position, null)

    /**
     * Like [project], but on a route that loops back or doubles back on itself it keeps the car
     * near [previousMeters] (where it was last), so a car at the start of a loop isn't placed at the
     * finish. Falls back to the closest point anywhere when nothing near fits (a long gap in signal).
     */
    fun projectNear(position: LatLng, previousMeters: Double?): RoutePosition {
        if (previousMeters != null) {
            val near = closest(position) { along -> along in (previousMeters - 500.0)..(previousMeters + 3_000.0) }
            if (near.metersOffRoute <= 300.0) return near
        }
        return closest(position) { true }
    }

    /**
     * How far along the route each of [places] is, given in the order they're driven. On a road driven
     * both ways, a place is on the way back when the one before it is already past there; a place that
     * plainly isn't after the one before it is put where it's closest.
     */
    fun alongInOrder(places: List<LatLng>): List<Double> {
        var from = 0.0
        return places.map { place ->
            val anywhere = project(place)
            val after = if (anywhere.metersAlong >= from - SAME_PLACE_METERS) anywhere else closest(place) { it >= from }
            val at = if (after.metersOffRoute <= anywhere.metersOffRoute + SAME_ROAD_METERS) after else anywhere
            from = at.metersAlong
            at.metersAlong
        }
    }

    private inline fun closest(position: LatLng, keep: (Double) -> Boolean): RoutePosition {
        var best = RoutePosition(0.0, Double.MAX_VALUE)
        for (i in 0 until points.size - 1) {
            val a = points[i]
            val b = points[i + 1]
            val metersPerDegLat = 111_320.0
            val metersPerDegLng = 111_320.0 * cos(toRadians(a.lat))
            val bx = (b.lng - a.lng) * metersPerDegLng
            val by = (b.lat - a.lat) * metersPerDegLat
            val px = (position.lng - a.lng) * metersPerDegLng
            val py = (position.lat - a.lat) * metersPerDegLat
            val lengthSquared = bx * bx + by * by
            val t = if (lengthSquared == 0.0) 0.0 else ((px * bx + py * by) / lengthSquared).coerceIn(0.0, 1.0)
            val dx = px - bx * t
            val dy = py - by * t
            val off = sqrt(dx * dx + dy * dy)
            if (off < best.metersOffRoute) {
                val segment = cumulative[i + 1] - cumulative[i]
                val along = cumulative[i] + segment * t
                if (keep(along)) best = RoutePosition(along, off)
            }
        }
        return best
    }

    private companion object {
        /** The two sides of a road, and a car park beside it, are closer together than this. */
        const val SAME_ROAD_METERS = 60.0
        /** Two places this close along the road are at the same spot (a rest area): either may come first. */
        const val SAME_PLACE_METERS = 300.0
    }
}

/**
 * Decodes an encoded polyline (Google's format, as OSRM and Valhalla return it) into points.
 * [precision] is the number of decimal places: 6 for OSRM's "polyline6", 5 for classic polylines.
 */
fun decodePolyline(encoded: String, precision: Int = 6): List<LatLng> {
    val factor = 10.0.pow(precision)
    val points = ArrayList<LatLng>()
    var index = 0
    var lat = 0L
    var lng = 0L
    fun nextValue(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            val b = encoded[index++].code - 63
            result = result or ((b and 0x1f).toLong() shl shift)
            shift += 5
            if (b < 0x20) break
        }
        return if (result and 1L != 0L) (result shr 1).inv() else result shr 1
    }
    while (index < encoded.length) {
        lat += nextValue()
        lng += nextValue()
        points += LatLng(lat / factor, lng / factor)
    }
    return points
}
