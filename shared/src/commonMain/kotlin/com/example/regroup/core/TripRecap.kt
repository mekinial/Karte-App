package com.example.regroup.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max

/** A point in a drawing, in pixels from the top left. */
data class DrawPoint(val x: Float, val y: Float)

/**
 * The shareable picture at the end of a drive: the route drawn as a line (the part the convoy drove
 * brighter), the meet's name and date, the figures, and a small "Driven together with Karte". It is
 * an image people post, so every drive is a little advert for the app. No map tiles (they'd need
 * the map's credit and a network) and no one's live positions: only the meet's own route.
 */
data class TripRecap(
    val title: String,
    val dateText: String,
    val trip: TripSummary,
    /** The whole route, fitted into the drawing box. */
    val route: List<DrawPoint>,
    /** The part the front car drove. */
    val driven: List<DrawPoint>,
    val start: DrawPoint?,
    val finish: DrawPoint?,
) {
    /** The four figures, value and label, in the order they're drawn. */
    val stats: List<Pair<String, String>>
        get() = listOf(
            trip.distanceValue to "driven",
            trip.durationValue to "on the road",
            trip.carsValue to if (trip.cars == 1) "car" else "cars",
            trip.regroupsValue to if (trip.regroups == 1) "regroup" else "regroups",
        )

    /** The same figures as two plain lists, for Swift (which sees Kotlin pairs as untyped). */
    val statValues: List<String> get() = stats.map { it.first }
    val statLabels: List<String> get() = stats.map { it.second }

    /** What goes with the picture when it's shared. */
    val shareText: String
        get() = "${trip.headline}: ${trip.distanceValue}, ${trip.carsValue} ${if (trip.cars == 1) "car" else "cars"}. " +
            "$title, driven together with Karte."

    companion object {
        const val FOOTER = "Driven together with Karte"

        /** Size of the picture: 1080 × 1350, the portrait shape Instagram and others show uncropped. */
        const val WIDTH = 1080f
        const val HEIGHT = 1350f
        /** Where the route is drawn inside the picture. */
        const val MAP_LEFT = 130f
        const val MAP_TOP = 340f
        const val MAP_WIDTH = 820f
        const val MAP_HEIGHT = 500f

        /** The recap for a convoy that has ended, or null before then. */
        fun of(state: ConvoyState, dateText: String): TripRecap? {
            val trip = state.trip ?: return null
            val points = state.route.points
            if (points.size < 2) return null
            val fit = fitter(points, MAP_LEFT, MAP_TOP, MAP_WIDTH, MAP_HEIGHT)
            val route = points.map(fit)
            val driven = drivenPart(state.route, trip.meters).map(fit)
            return TripRecap(state.title, dateText, trip, route, driven, route.first(), route.last())
        }

        /** The route up to [meters] along it. */
        internal fun drivenPart(route: Route, meters: Double): List<LatLng> {
            if (meters <= 0) return emptyList()
            val pts = route.points
            val out = mutableListOf(pts.first())
            var done = 0.0
            for (i in 1 until pts.size) {
                val leg = distanceMeters(pts[i - 1], pts[i])
                if (done + leg >= meters) {
                    out += route.pointAt(meters)
                    return out
                }
                done += leg
                out += pts[i]
            }
            return out
        }

        /**
         * Turns lat/lng into pixels so [points] fill the box (keeping their shape: a kilometre east
         * is as long as a kilometre north), centred, north up.
         */
        internal fun fitter(points: List<LatLng>, left: Float, top: Float, width: Float, height: Float): (LatLng) -> DrawPoint {
            val midLat = (points.minOf { it.lat } + points.maxOf { it.lat }) / 2
            val squash = cos(midLat * PI / 180)
            val xs = points.map { it.lng * squash }
            val ys = points.map { it.lat }
            val spanX = max(xs.max() - xs.min(), 1e-6)
            val spanY = max(ys.max() - ys.min(), 1e-6)
            val scale = minOf(width / spanX, height / spanY)
            val offX = left + (width - spanX * scale) / 2
            val offY = top + (height - spanY * scale) / 2
            val minX = xs.min()
            val maxY = ys.max()
            return { p ->
                DrawPoint(
                    (offX + (p.lng * squash - minX) * scale).toFloat(),
                    (offY + (maxY - p.lat) * scale).toFloat(),
                )
            }
        }
    }
}
