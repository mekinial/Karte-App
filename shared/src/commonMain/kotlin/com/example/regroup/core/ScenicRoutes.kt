package com.example.regroup.core

import kotlin.math.abs
import kotlin.math.max

/**
 * Scenic routes: an organiser can bend the route away from the fastest road, either by dropping
 * pass-through points on the map ("go along the coast road") or by loading a route planned
 * elsewhere as a GPX file. Pass-through points are not stops: nobody stops there, they only
 * shape the road the route, the directions and the Google Maps hand-off follow.
 */
object ScenicRoutes {
    /** The backend keeps at most this many places per meet: stops and pass-through points together. */
    const val MAX_PLACES = 10
    /** A meet's road line is kept to this many points (the backend allows 2000). */
    const val MAX_PATH_POINTS = 1800
    /** A loaded route gets a pass-through point about this often, so directions keep to it. */
    const val GPX_VIA_EVERY_METERS = 8_000.0

    /**
     * Every place the route goes through, in order: the meeting point, the pass-through points in
     * the order they were dropped, the finish. Each stop goes in where it adds the least driving.
     */
    fun orderedPlaces(start: LatLng, stops: List<LatLng>, via: List<LatLng>, finish: LatLng): List<LatLng> {
        val middle = via.toMutableList()
        for (stop in stops) {
            val line = listOf(start) + middle + finish
            val best = (0 until line.size - 1).minByOrNull { i ->
                distanceMeters(line[i], stop) + distanceMeters(stop, line[i + 1]) - distanceMeters(line[i], line[i + 1])
            } ?: 0
            middle.add(best, stop)
        }
        return listOf(start) + middle + finish
    }

    /**
     * Thins [points] to at most [maxPoints] while keeping the road's shape (Douglas–Peucker,
     * loosening the tolerance until it fits). The first and last points are always kept.
     */
    fun simplify(points: List<LatLng>, maxPoints: Int = MAX_PATH_POINTS): List<LatLng> {
        if (points.size <= maxPoints) return points
        var tolerance = 2.0
        while (true) {
            val kept = douglasPeucker(points, tolerance)
            if (kept.size <= maxPoints) return kept
            tolerance *= 1.6
        }
    }

    /**
     * Pass-through points spread along [path] (not at its ends), about every [everyMeters], at most
     * [max]: enough for turn-by-turn directions to keep to a route that isn't the fastest one.
     */
    fun viaAlong(path: List<LatLng>, everyMeters: Double = GPX_VIA_EVERY_METERS, max: Int = MAX_PLACES - 1): List<LatLng> {
        if (path.size < 2) return emptyList()
        val route = Route(path)
        val length = route.lengthMeters
        val count = minOf(max, (length / everyMeters).toInt() - 1).coerceAtLeast(0)
        if (count == 0) return emptyList()
        val step = length / (count + 1)
        return (1..count).map { route.pointAt(it * step) }
    }

    private fun douglasPeucker(points: List<LatLng>, tolerance: Double): List<LatLng> {
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.size - 1] = true
        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.add(0 to points.size - 1)
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeLast()
            var worst = -1
            var worstDistance = 0.0
            for (i in a + 1 until b) {
                val d = offLine(points[i], points[a], points[b])
                if (d > worstDistance) {
                    worstDistance = d
                    worst = i
                }
            }
            if (worst >= 0 && worstDistance > tolerance) {
                keep[worst] = true
                stack.add(a to worst)
                stack.add(worst to b)
            }
        }
        return points.filterIndexed { i, _ -> keep[i] }
    }

    /** Roughly how far (metres) [p] is from the straight line [a]–[b]. Fine for small distances. */
    private fun offLine(p: LatLng, a: LatLng, b: LatLng): Double {
        val ab = distanceMeters(a, b)
        if (ab < 1) return distanceMeters(a, p)
        val ap = distanceMeters(a, p)
        val bp = distanceMeters(b, p)
        // Heron's formula: the triangle's area over its base is its height.
        val s = (ab + ap + bp) / 2
        val area = kotlin.math.sqrt(max(0.0, s * (s - ab) * (s - ap) * (s - bp)))
        return 2 * area / ab
    }
}

/** A route loaded from a GPX file: its name (if it has one) and its points. */
data class GpxRoute(val name: String, val points: List<LatLng>)

/**
 * Reads the track (`<trkpt>`) or route (`<rtept>`) points of a GPX file, the format route
 * planners export. Returns null when it has fewer than two points.
 */
object Gpx {
    private val trackPoint = Regex("""<trkpt\b([^>]*)>""")
    private val routePoint = Regex("""<rtept\b([^>]*)>""")
    private val lat = Regex("""\blat\s*=\s*["']([-0-9.eE+]+)["']""")
    private val lon = Regex("""\blon\s*=\s*["']([-0-9.eE+]+)["']""")
    private val name = Regex("""<name>\s*(?:<!\[CDATA\[)?(.*?)(?:]]>)?\s*</name>""", RegexOption.DOT_MATCHES_ALL)

    fun parse(text: String): GpxRoute? {
        // Many planners export both a track and a route of the same drive: the track follows the roads, so it wins.
        val tracks = read(trackPoint, text).ifEmpty { read(routePoint, text) }
        // Drop repeated points (some planners write each point twice).
        val points = tracks.filterIndexed { i, p -> i == 0 || distanceMeters(tracks[i - 1], p) > 0.5 }
        if (points.size < 2) return null
        val title = name.find(text)?.groupValues?.get(1)?.trim().orEmpty()
            .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").take(60)
        return GpxRoute(title.ifBlank { "Loaded route" }, points)
    }

    private fun read(pattern: Regex, text: String): List<LatLng> = pattern.findAll(text).mapNotNull { m ->
        val attrs = m.groupValues[1]
        val la = lat.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: return@mapNotNull null
        val lo = lon.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: return@mapNotNull null
        if (abs(la) > 90 || abs(lo) > 180) null else LatLng(la, lo)
    }.toList()
}

/** The words and limits of the new-meet route editor, the same on both phones. */
object RouteShaping {
    /** The road line to draw: the fetched one, or a straight line through the places until it comes. */
    fun line(draft: MeetDraft, fetched: List<LatLng>?): List<LatLng> {
        fetched?.let { return it }
        val start = draft.meetingPoint ?: return emptyList()
        val finish = draft.destination ?: return emptyList()
        return ScenicRoutes.orderedPlaces(start.location, draft.stops.map { it.location }, draft.via, finish.location)
    }

    /** One line under the map saying what the route is. */
    fun summary(draft: MeetDraft, fetched: List<LatLng>?, fetching: Boolean): String {
        val length = formatDistance(Route(line(draft, fetched)).lengthMeters)
        val loaded = draft.loadedRoute
        val n = draft.via.size
        return when {
            loaded != null -> "Following “${loaded.name}”, $length. Directions keep to it."
            fetched == null && fetching -> "Finding the road…"
            fetched == null -> "No signal: showing a straight line for now."
            n == 0 -> "Fastest way, $length. Tap the map to send the route along a road you like."
            else -> "Scenic route through $n point${if (n == 1) "" else "s"}, $length. Tap a point again to remove it."
        }
    }

    /** A warning when a loaded route starts well away from the meeting point, or null. */
    fun startWarning(draft: MeetDraft): String? {
        val loaded = draft.loadedRoute ?: return null
        val start = draft.meetingPoint ?: return null
        val gap = distanceMeters(loaded.points.first(), start.location)
        return if (gap > 1_000) "The loaded route starts ${formatDistance(gap)} from the meeting point." else null
    }

    /** How many pass-through points can still be added (stops count towards the limit too). */
    fun room(draft: MeetDraft): Int = ScenicRoutes.MAX_PLACES - draft.stops.size - draft.via.size

    fun tooMany(draft: MeetDraft): String =
        "That's the most pass-through points a route can have (${ScenicRoutes.MAX_PLACES - draft.stops.size})."

    const val PICK_PLACES_FIRST = "Choose where to meet and where it ends, then shape the route here."
    const val UNREADABLE_FILE = "Couldn't read that file (GPX files up to 5 MB)."
    const val NO_ROUTE_IN_FILE = "That file has no route in it. Export the route as GPX and try again."
    const val MAX_GPX_BYTES = 5 * 1024 * 1024
}
