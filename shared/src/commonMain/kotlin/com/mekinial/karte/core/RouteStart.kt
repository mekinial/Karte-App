package com.mekinial.karte.core

import kotlin.concurrent.Volatile

/**
 * Directions started away from any road (a big car park, a beach) begin off their own route. That
 * isn't "Off route, finding a new route…", which would show until you drove out: until you've been on
 * the route once, both phones say how far away it starts. One for all directions; [begin] with each start.
 */
class RouteStart {
    @Volatile private var joined = false
    @Volatile private var here: LatLng? = null
    @Volatile private var askedFrom: LatLng? = null

    /** Until you've been on the route: then the other two calls have nothing more to work out. */
    val needsRoute: Boolean get() = !joined

    fun begin() {
        joined = false
        here = null
        askedFrom = null
    }

    /**
     * Call while nothing says you're off the route. Once you're really on it, leaving it means a new
     * route. (The first update after starting never says you're off it, so [me] is checked.)
     */
    fun onRoute(line: List<LatLng>, me: LatLng) {
        if (!joined && line.size >= 2 && Route(line).project(me).metersOffRoute <= ON_ROUTE_METERS) joined = true
    }

    /** While you're off the route at [me]: how far away it starts (metres), or null when you've left it on the way. */
    fun metersToStart(line: List<LatLng>, me: LatLng): Double? {
        if (joined || line.size < 2) return null
        here = me
        if (askedFrom == null) askedFrom = me
        return Route(line).project(me).metersOffRoute
    }

    /**
     * Whether being off the route calls for a new one. Before you've reached it, only once you've
     * moved [ASK_AGAIN_METERS] (out of another exit, say): the shared routing server is for light use.
     */
    fun wantsNewRoute(): Boolean {
        if (joined) return true
        val from = askedFrom ?: return false
        val now = here ?: return false
        if (distanceMeters(from, now) < ASK_AGAIN_METERS) return false
        askedFrom = now
        return true
    }

    companion object {
        /** As close as the directions themselves count as on the route. */
        const val ON_ROUTE_METERS = 50.0
        const val ASK_AGAIN_METERS = 150.0
    }
}
