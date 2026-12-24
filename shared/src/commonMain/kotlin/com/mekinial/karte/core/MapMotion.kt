package com.mekinial.karte.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Smooth movement for the convoy maps (phone and car screens).
 *
 * Another driver's position arrives every few seconds (see [SendPacer]), so drawing each as it
 * comes makes the cars hop and pause. Instead each car is drawn moving all the time: between
 * updates it carries on at its recent pace, and when a new position arrives it is eased onto it
 * over [BLEND_SECONDS] rather than jumping. The camera follows the smoothed cars on every frame,
 * with gentle easing on zoom, tilt and turning, so the whole picture glides instead of pulsing.
 *
 * As on Waze, the view follows the convoy's speed: close in and flatter in town, so turns and side
 * streets show, and further out and more tilted on the expressway, so more of the road ahead shows.
 *
 * The maps call [update] with each new state and [frame] on every screen refresh, with times
 * from the same clock (in milliseconds). Handing the map its lines and cars is the heavy part, so each
 * [Frame] says what has moved enough to see; the maps leave the rest as it is.
 */
class MapMotion {
    private class Track(
        var baseMeters: Double, // where the car was drawn at [baseAt]
        var baseAt: Long,
        var targetMeters: Double, // where it should be drawn at [baseAt] + the blend
        var pace: Double, // metres a second, carried on after the blend
        var reported: Double, // the last position the convoy gave
        var reportedSpeed: Double,
        var reportedAt: Long,
        var carried: Boolean, // the convoy itself carried it on (see Car.pace)
        var blend: Double = BLEND_SECONDS, // how long it takes to get to the target
        var coast: Double = COAST_SECONDS, // how long it carries on after the blend
    )

    /** Where the map looks: [heading] null means keep the map's own turn (while gathering). */
    data class Camera(val center: LatLng, val zoom: Double, val pitch: Double, val heading: Double?)

    /**
     * One frame: where each car is drawn (metres along the route), where the camera looks, and the
     * route lines that end at the front and back cars. The draw… flags say what has to be drawn again;
     * a frame counts as drawn once it's given out (after a new map style, call [redrawAll]).
     */
    class Frame internal constructor(
        val meters: Map<String, Double>,
        val camera: Camera?,
        val drawCars: Boolean,
        val drawDriven: Boolean,
        val drawConvoy: Boolean,
        val drawAhead: Boolean,
        private val route: Route,
        private val tail: Double?, // the back and front car on the road; null before and after the drive
        private val front: Double?,
    ) {
        // As in ConvoyState (drivenLine, convoyLine, aheadLine), from the cars as drawn. Cut only when asked for.
        val drivenLine: List<LatLng> get() = tail?.let { route.slice(0.0, it) }.orEmpty()
        val convoyLine: List<LatLng> get() = if (front != null && tail != null) route.slice(tail, front) else emptyList()
        val aheadLine: List<LatLng> get() = front?.let { route.slice(it, route.lengthMeters) } ?: route.points
    }

    /**
     * For the car screens: on the road, follow your own car, low on the screen with the road ahead above
     * it, as Waze does. Off, or when you're only watching, the whole convoy is in view.
     */
    var followMe = false

    /** How tall the visible part of the map is, in points (dp), to know how far ahead to look. */
    var viewHeight = 0.0

    private val tracks = HashMap<String, Track>()
    private var last: ConvoyState? = null
    private var eased: Camera? = null
    private var easedAt = 0L
    private var easedSpeed: Double? = null
    private var speedAt = 0L
    private var shownRoute: Pair<Route, Camera>? = null

    // What the map shows now: the cars' places, and where each line starts or ends (metres along the route).
    private var carsDrawn: Map<String, Double>? = null
    private var before: Map<String, Double>? = null // the previous frame's cars
    private var linesOn: Route? = null
    private var linesDriving = false
    private var drivenTo = 0.0
    private var convoyFrom = 0.0
    private var convoyTo = 0.0
    private var aheadFrom = 0.0

    /** The next frame draws the cars again (their labels or colours may have changed). A new state does this by itself. */
    fun redrawCars() {
        carsDrawn = null
    }

    /** The next frame draws everything again: the map has a new style, so it's empty. */
    fun redrawAll() {
        carsDrawn = null
        linesOn = null
    }

    /** Takes in a new convoy state. Calling it again with the same state changes nothing. */
    fun update(state: ConvoyState, nowMs: Long) {
        if (state === last) return
        last = state
        redrawCars()
        val ids = state.cars.mapTo(HashSet()) { it.id }
        tracks.keys.retainAll(ids)
        for (car in state.cars) {
            val m = car.metersAlongRoute
            val t = tracks[car.id]
            if (t == null || abs(drawn(t, nowMs, state) - m) > JUMP_METERS) {
                // New, or moved a long way at once (a fresh fix after a tunnel): put it straight there.
                tracks[car.id] = Track(m, nowMs, m, 0.0, m, car.speedKmh, nowMs, car.pace != null)
                continue
            }
            // Another car's update: this one's position hasn't changed, so leave its motion alone.
            if (m == t.reported && car.speedKmh == t.reportedSpeed) {
                // Unless the convoy was carrying it on and no longer is: nothing's been heard for too long.
                if (car.pace != null && t.pace != 0.0 && nowMs - t.reportedAt >= HELD_MS) {
                    t.baseMeters = drawn(t, nowMs, state)
                    t.targetMeters = t.baseMeters
                    t.baseAt = nowMs
                    t.pace = 0.0
                }
                continue
            }
            val seconds = (nowMs - t.reportedAt) / 1000.0
            // Its pace from the last two positions (true even when the practice drive runs fast),
            // or from its speed when there's only one.
            val pace = when {
                car.speedKmh < 1.0 -> 0.0 // it has stopped: it isn't carried on past there
                // Already carried on between its positions, so the last two say nothing about its speed.
                car.pace != null -> car.pace
                t.carried -> 0.0 // crawling now, and [reported] was only an estimate
                seconds in 0.2..10.0 -> ((m - t.reported) / seconds).coerceAtLeast(0.0)
                else -> car.speedKmh / 3.6
            }
            // It has slowed down since its last position, so it isn't carried on at its average until now.
            val slowing = if (car.pace == null && car.speedKmh < t.reportedSpeed) car.speedKmh / ((car.speedKmh + t.reportedSpeed) / 2) else 1.0
            t.baseMeters = drawn(t, nowMs, state)
            t.baseAt = nowMs
            t.pace = pace * slowing
            // Drawn too far (it braked): it rolls back gently instead of jumping back.
            t.blend = when {
                t.baseMeters <= m + t.pace * BLEND_SECONDS -> BLEND_SECONDS
                t.pace < 0 -> BLEND_BACK_SECONDS // really driving back: keep up with it
                else -> max(BLEND_BACK_SECONDS, (t.baseMeters - m) / BACK_METERS_PER_SECOND)
            }
            t.targetMeters = m + t.pace * t.blend
            t.reported = m
            t.reportedSpeed = car.speedKmh
            t.reportedAt = nowMs
            t.carried = car.pace != null
            // Long enough to reach the next position, if it comes about as soon as this one did.
            t.coast = if (car.pace != null) CARRIED_COAST_SECONDS else (seconds * 1.5 - t.blend).coerceIn(COAST_SECONDS, MAX_COAST_SECONDS)
        }
    }

    /**
     * Where every car is drawn at [nowMs], and the camera that follows them; without [withCamera]
     * (while following your own car with [follow]) the frame has no camera.
     */
    fun frame(state: ConvoyState, nowMs: Long, withCamera: Boolean = true): Frame {
        update(state, nowMs)
        val meters = HashMap<String, Double>(state.cars.size)
        for (car in state.cars) {
            meters[car.id] = tracks[car.id]?.let { drawn(it, nowMs, state) } ?: car.metersAlongRoute
        }
        val route = state.route
        // As in ConvoyState (drivenLine, convoyLine, aheadLine), from the cars as drawn.
        val driving = state.phase == ConvoyPhase.DRIVING && meters.isNotEmpty()
        val front = if (driving) meters.values.max() else null
        val tail = if (driving) meters.values.min() else null
        val camera = if (withCamera) convoyCamera(state, meters, nowMs) else null
        val point = metersPerPoint(eased?.center?.lat ?: route.start.lat, eased?.zoom ?: FOLLOW_ZOOM)
        val still = meters == before
        before = meters

        val shown = carsDrawn
        val drawCars = shown == null || shown.size != meters.size ||
            meters.any { (id, m) -> shown[id].let { it == null || abs(it - m) > point * SEEN_POINTS } }
        if (drawCars) carsDrawn = meters

        // The lines end under the cars, so their ends may trail a little while the cars move; once the
        // cars stand still they're put exactly right. The road ahead may also start further back, as
        // long as the convoy's own line, wider and on top, covers it: it's by far the longest to redraw.
        var drawDriven = false
        var drawConvoy = false
        var drawAhead = false
        if (linesOn !== route || linesDriving != driving) {
            drawDriven = true
            drawConvoy = true
            drawAhead = true
        } else if (front != null && tail != null) {
            val slack = point * if (still) SEEN_POINTS else LINE_POINTS
            drawDriven = abs(tail - drivenTo) > slack
            drawAhead = aheadFrom < tail - slack || aheadFrom > front + slack || front - aheadFrom > slack * AHEAD_SLACK
            drawConvoy = drawDriven || drawAhead || abs(tail - convoyFrom) > slack || abs(front - convoyTo) > slack
        }
        linesOn = route
        linesDriving = driving
        if (drawDriven) drivenTo = tail ?: 0.0
        if (drawAhead) aheadFrom = front ?: 0.0
        if (drawConvoy) {
            convoyFrom = tail ?: 0.0
            convoyTo = front ?: 0.0
        }
        return Frame(meters, camera, drawCars, drawDriven, drawConvoy, drawAhead, route, tail, front)
    }

    /**
     * Eases the camera towards [target] (used while following your own car with directions).
     * [frame] does the same for the convoy view.
     */
    fun follow(target: Camera, nowMs: Long): Camera {
        if (!followMe) return ease(target, nowMs, CENTER_SECONDS_FOLLOWING)
        val fast = last?.myCar?.let { speedFactor(easeSpeed(it.speedKmh, nowMs)) } ?: 0.0
        return ease(lookAhead(target.copy(zoom = target.zoom - FOLLOW_ZOOM_OUT * fast)), nowMs, CENTER_SECONDS_FOLLOWING)
    }

    /** Starts easing from [camera], the map's own (after you've moved it by hand). */
    fun resetCamera(camera: Camera, nowMs: Long) {
        eased = camera
        easedAt = nowMs
    }

    private fun convoyCamera(state: ConvoyState, meters: Map<String, Double>, nowMs: Long): Camera? {
        if (meters.isEmpty()) return ease(wholeRoute(state.route), nowMs, CENTER_SECONDS)
        val mine = if (followMe && state.phase == ConvoyPhase.DRIVING) state.myCar else null
        if (mine != null) return ease(myCamera(state, mine, meters[mine.id] ?: mine.metersAlongRoute, nowMs), nowMs, CENTER_SECONDS)
        // Halfway between the front and back car, zoomed out to fit both, so a car cut off stays in view.
        val front = meters.values.max()
        val back = meters.values.min()
        val middle = (front + back) / 2
        val span = if (meters.size < 2) 0.0 else front - back
        val gathering = state.isGathering
        val at = state.route.pointAt(middle)
        val fast = speedFactor(convoySpeed(state, nowMs))
        val pitch = if (gathering) 45.0 else if (span > 900) 40.0 else TOWN_PITCH + (ROAD_PITCH - TOWN_PITCH) * fast
        val roomy = max(11.0, 15.5 - log2(max(1.0, span / 450)) - SPEED_ZOOM_OUT * fast)
        val target = Camera(
            center = at,
            zoom = if (gathering) 16.5 else min(roomy, max(MIN_ZOOM, zoomToFit(span, at.lat, pitch))),
            pitch = pitch,
            heading = if (gathering) null else bearingDegrees(at, state.route.pointAt(middle + 120)),
        )
        return ease(target, nowMs, CENTER_SECONDS)
    }

    /**
     * The closest zoom at which a convoy [span] metres long, with the camera at its middle, fits the height
     * of the map. A phone has room to spare; a car screen can be less than half as tall.
     */
    private fun zoomToFit(span: Double, lat: Double, pitch: Double): Double {
        val room = viewHeight / 2 - EDGE_POINTS
        if (room <= 0 || span <= 0) return Double.MAX_VALUE // no size yet, or one car
        // The map's eye is 1.5 heights away. On a tilted map what's nearer looks bigger, so the back of the convoy needs the most room.
        val eye = viewHeight * 1.5
        val tilt = pitch * PI / 180
        val half = room * eye / (eye * cos(tilt) + room * sin(tilt)) // half the convoy, in points on the ground
        return log2(half / (span / 2) * metersPerPoint(lat, 0.0))
    }

    private fun myCamera(state: ConvoyState, car: Car, meters: Double, nowMs: Long): Camera {
        val fast = speedFactor(easeSpeed(car.speedKmh, nowMs))
        val at = car.offRoute ?: state.route.pointAt(meters)
        return lookAhead(
            Camera(
                center = at,
                zoom = FOLLOW_ZOOM - FOLLOW_ZOOM_OUT * fast,
                pitch = TOWN_PITCH + (ROAD_PITCH - TOWN_PITCH) * fast,
                // On a detour the route doesn't say which way you face: keep the map's turn.
                heading = if (car.offRoute != null) null else state.route.headingAt(meters),
            ),
        )
    }

    /**
     * [camera] moved up the road, so what was in the middle sits lower on the screen. It uses the map's
     * turn as drawn now, not the one it's turning to, so a corner doesn't swing the map sideways.
     */
    private fun lookAhead(camera: Camera): Camera {
        val heading = (eased?.heading ?: camera.heading) ?: return camera
        val ahead = viewHeight * LOOK_AHEAD * metersPerPoint(camera.center.lat, camera.zoom) / cos(camera.pitch * PI / 180)
        val turn = heading * PI / 180
        val north = ahead * cos(turn) / 111_320
        val east = ahead * sin(turn) / (111_320 * cos(camera.center.lat * PI / 180))
        return camera.copy(center = LatLng(camera.center.lat + north, camera.center.lng + east))
    }

    /** No cars to follow yet (joining, or a car screen before the drive): the whole route, from straight above. */
    private fun wholeRoute(route: Route): Camera = shownRoute?.takeIf { it.first === route }?.second ?: run {
        val south = route.points.minOf { it.lat }
        val north = route.points.maxOf { it.lat }
        val west = route.points.minOf { it.lng }
        val east = route.points.maxOf { it.lng }
        val center = LatLng((south + north) / 2, (west + east) / 2)
        val span = max(distanceMeters(LatLng(south, center.lng), LatLng(north, center.lng)), distanceMeters(LatLng(center.lat, west), LatLng(center.lat, east)))
        // At zoom 0 the world, 40,075 km round, is 512 points wide; the route gets about 260 of them, which fits a car screen.
        val fits = log2(40_075_000 * cos(center.lat * PI / 180) / 512 * 260 / max(1.0, span))
        val zoom = if (span < 1) 10.5 else fits.coerceIn(2.0, 15.0)
        Camera(center, zoom, pitch = 0.0, heading = null).also { shownRoute = route to it }
    }

    /**
     * The convoy's speed, smoothed over a few seconds so a red light or a burst of speed doesn't make
     * the map pump in and out. The middle speed of the cars still sending (a stopped car or one
     * without signal doesn't pull it around).
     */
    private fun convoySpeed(state: ConvoyState, nowMs: Long): Double {
        val speeds = state.cars.filter { it.id !in state.signalLostIds }.map { it.speedKmh }.sorted()
        return easeSpeed(if (speeds.isEmpty()) 0.0 else speeds[speeds.size / 2], nowMs)
    }

    private fun easeSpeed(raw: Double, nowMs: Long): Double {
        val from = easedSpeed
        val seconds = ((nowMs - speedAt) / 1000.0).coerceIn(0.0, 1.0)
        speedAt = nowMs
        val next = if (from == null) raw else from + (raw - from) * (1 - exp(-seconds / SPEED_SECONDS))
        easedSpeed = next
        return next
    }

    private fun ease(target: Camera, nowMs: Long, centerSeconds: Double): Camera {
        val from = eased
        val seconds = ((nowMs - easedAt) / 1000.0).coerceIn(0.0, 0.25)
        easedAt = nowMs
        if (from == null) {
            eased = target
            return target
        }
        fun step(time: Double) = if (time <= 0) 1.0 else 1 - exp(-seconds / time)
        val c = step(centerSeconds)
        val heading = when {
            target.heading == null -> from.heading
            from.heading == null -> target.heading
            else -> {
                val turn = ((target.heading - from.heading + 540.0) % 360.0) - 180.0
                (from.heading + turn * step(HEADING_SECONDS) + 360.0) % 360.0
            }
        }
        val next = Camera(
            center = LatLng(from.center.lat + (target.center.lat - from.center.lat) * c, from.center.lng + (target.center.lng - from.center.lng) * c),
            zoom = from.zoom + (target.zoom - from.zoom) * step(ZOOM_SECONDS),
            pitch = from.pitch + (target.pitch - from.pitch) * step(ZOOM_SECONDS),
            heading = heading,
        )
        eased = next
        return next
    }

    private fun drawn(t: Track, nowMs: Long, state: ConvoyState): Double {
        val s = ((nowMs - t.baseAt) / 1000.0).coerceAtLeast(0.0)
        val m = if (s < t.blend) {
            t.baseMeters + (t.targetMeters - t.baseMeters) * (s / t.blend)
        } else {
            // Carries on at its pace for a little while; a car that goes quiet stops rather than drifting on.
            t.targetMeters + t.pace * min(s - t.blend, t.coast)
        }
        return m.coerceIn(0.0, state.route.lengthMeters)
    }

    companion object {
        /** How long a car takes to ease onto a new position. */
        const val BLEND_SECONDS = 1.0

        /** The same when it was drawn too far and has to go back. */
        const val BLEND_BACK_SECONDS = 2.5
        private const val BACK_METERS_PER_SECOND = 8.0

        /** How long a car carries on past its last position when no new one comes: at least, and at most. */
        const val COAST_SECONDS = 2.0
        const val MAX_COAST_SECONDS = 8.0

        /** The same for a car the convoy itself carries on: until the convoy is looked at again (every 5 s). */
        const val CARRIED_COAST_SECONDS = 5.0

        /** Not moved by the convoy for this long, a car it was carrying on is held where it is. */
        private const val HELD_MS = 1_000L

        /** A car that moved further than this at once is put straight there. */
        const val JUMP_METERS = 1500.0

        /** Town speed and below: the closest view. Expressway speed and above: the furthest. */
        const val TOWN_KMH = 40.0
        const val ROAD_KMH = 90.0

        /** How much further out (zoom levels) the map is at expressway speed. */
        const val SPEED_ZOOM_OUT = 1.0

        /** Zoomed out no further than this, however far behind a car is. */
        private const val MIN_ZOOM = 9.0

        /** Room kept above the front car and below the back one, in points: half a car and its name. */
        private const val EDGE_POINTS = 32.0

        /** Following your own car: closer than the whole convoy, and further out at speed. */
        const val FOLLOW_ZOOM = 16.3
        const val FOLLOW_ZOOM_OUT = 1.3

        /** Your car sits this part of the map's height below the middle. */
        private const val LOOK_AHEAD = 0.18
        const val TOWN_PITCH = 50.0
        const val ROAD_PITCH = 62.0

        /** A move smaller than this many points (a sixth of a pixel on a sharp phone) can't be seen, so it isn't drawn. */
        private const val SEEN_POINTS = 0.05

        /** How far a line's end may trail the car on top of it, in points; a car is about 30 long. */
        private const val LINE_POINTS = 6.0

        /** How many times that the road ahead may start behind the front car, under the convoy's line. */
        private const val AHEAD_SLACK = 4.0

        /** How many metres one point on the screen covers, at the middle of a map at [zoom]. */
        private fun metersPerPoint(lat: Double, zoom: Double): Double = 40_075_000 * cos(lat * PI / 180) / 512 / 2.0.pow(zoom)

        /**
         * Whether moving the map from [from] to [to] would show. Every move draws the whole map again, so a
         * map that has all but settled (at a red light, say) is left to rest: cooler phone, longer battery.
         */
        fun isVisibleMove(from: Camera?, to: Camera): Boolean {
            if (from == null) return true
            val point = metersPerPoint(to.center.lat, to.zoom)
            val north = abs(to.center.lat - from.center.lat) * 111_320
            val east = abs(to.center.lng - from.center.lng) * 111_320 * cos(to.center.lat * PI / 180)
            val a = from.heading
            val b = to.heading
            val turn = if (a == null || b == null) (if (a == b) 0.0 else 360.0) else abs((b - a + 540.0) % 360.0 - 180.0)
            // Zoom, tilt and turn: about as much as SEEN_POINTS near the edge of a phone's map.
            return north + east > point * SEEN_POINTS || abs(to.zoom - from.zoom) > 0.0002 || abs(to.pitch - from.pitch) > 0.01 || turn > 0.01
        }

        /** 0 at town speed, 1 at expressway speed, in between in between. */
        fun speedFactor(kmh: Double): Double = ((kmh - TOWN_KMH) / (ROAD_KMH - TOWN_KMH)).coerceIn(0.0, 1.0)

        // How quickly the camera catches up (seconds to cover about two thirds of the way).
        private const val CENTER_SECONDS = 0.15
        private const val CENTER_SECONDS_FOLLOWING = 0.5
        private const val ZOOM_SECONDS = 1.2
        private const val HEADING_SECONDS = 0.7
        private const val SPEED_SECONDS = 4.0
    }
}
