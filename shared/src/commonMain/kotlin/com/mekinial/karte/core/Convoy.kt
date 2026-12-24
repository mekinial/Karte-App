package com.mekinial.karte.core

import kotlin.math.max
import kotlin.math.roundToInt

data class Car(
    val id: String,
    val driver: String,
    val metersAlongRoute: Double,
    val speedKmh: Double,
    /**
     * Where the car really is, when that's more than [OFF_ROUTE_METERS] from the route (a detour or
     * wrong turn); null on the route. The map draws it there; the gap check still uses [metersAlongRoute].
     */
    val offRoute: LatLng? = null,
    /**
     * Metres a second at which [metersAlongRoute] is already being carried on between the car's own
     * positions (see [LiveConvoy]), negative when it's driving back; null when it only changes with a new position.
     */
    val pace: Double? = null,
) {
    /** The letter on the car's badge on the map. */
    val initial: String get() = driver.trim().firstOrNull()?.uppercase() ?: "?"

    companion object {
        /** Further than this from the route, a car is drawn where it is, labelled "off route". */
        const val OFF_ROUTE_METERS = 300.0
    }
}

/**
 * The distance between two cars that follow each other on the route, and roughly how long the car
 * behind needs to cover it, at the faster of the two cars' speeds: one of them slowing down for a
 * light doesn't make a gap that takes 25 s to close look like one of a minute and a half.
 */
data class Gap(val ahead: Car, val behind: Car, val meters: Double) {
    val seconds: Double get() = meters / (max(max(ahead.speedKmh, behind.speedKmh), MIN_SPEED_KMH) / 3.6)

    /** False when both cars are crawling or stopped (lights, a queue): a time would say nothing then. */
    val hasTime: Boolean get() = max(ahead.speedKmh, behind.speedKmh) >= MIN_SPEED_KMH

    companion object {
        /** Stops two slow cars from turning a short gap into a huge time. */
        const val MIN_SPEED_KMH = 20.0
    }
}

sealed interface GapStatus {
    /** Every car is within the allowed gap of the car in front. */
    data object Together : GapStatus

    /**
     * The convoy has split. [cutOff] are the cars behind the first gap that is too big,
     * [widest] is the biggest gap in the convoy, and [firstBreak] is the gap in front of [cutOff].
     * [breaks] are all the gaps that are too big, each as the cars in front of it and those behind it.
     */
    data class Spread(val widest: Gap, val cutOff: List<Car>, val firstBreak: Gap = widest, val breaks: Set<String> = emptySet()) : GapStatus
}

object GapDetector {
    /**
     * A gap is too big when it is longer than [maxGapMeters], or, when [maxGapSeconds] is set,
     * when it would take longer than that to close (useful in town, where 600 m can be 2 minutes).
     *
     * A gap that was already too big (in [brokenBefore]: the same cars in front of it and behind it, in
     * any order) has to close to [REJOIN] of that first. Positions arrive a few seconds apart, so a measured gap swings by 100 m or more on an
     * expressway: with one limit, a car hovering around it would be split and together every second.
     */
    fun check(cars: List<Car>, maxGapMeters: Double, maxGapSeconds: Double? = null, brokenBefore: Set<String> = emptySet()): GapStatus {
        if (cars.size < 2) return GapStatus.Together
        val ordered = cars.sortedByDescending { it.metersAlongRoute }
        val gaps = ordered.zipWithNext { ahead, behind ->
            Gap(ahead, behind, ahead.metersAlongRoute - behind.metersAlongRoute)
        }
        fun Gap.isOver(part: Double) = meters > maxGapMeters * part || (maxGapSeconds != null && seconds > maxGapSeconds * part)
        fun sides(i: Int): String = listOf(ordered.take(i + 1), ordered.drop(i + 1)).joinToString("|") { side -> side.map { it.id }.sorted().joinToString(",") }
        val broken = gaps.indices.filter { gaps[it].isOver(1.0) || (brokenBefore.isNotEmpty() && gaps[it].isOver(REJOIN) && sides(it) in brokenBefore) }
        if (broken.isEmpty()) return GapStatus.Together
        val firstBreak = broken.first()
        return GapStatus.Spread(
            widest = gaps.maxBy { it.meters },
            cutOff = ordered.drop(firstBreak + 1),
            firstBreak = gaps[firstBreak],
            breaks = broken.mapTo(HashSet()) { sides(it) },
        )
    }

    /** A split is over once the gap is down to this part of the limit. */
    const val REJOIN = 0.75
}

enum class ConvoyPhase {
    /** Cars are arriving at the meeting point; nobody has set off. */
    GATHERING,
    DRIVING,
    /** The convoy was ended; location sharing is off. */
    ENDED,
}

data class ConvoyState(
    val route: Route,
    val cars: List<Car>,
    val maxGapMeters: Double,
    val messages: List<String> = emptyList(),
    /** The meet this convoy is for. */
    val title: String = "Convoy",
    val destinationName: String = "Destination",
    /** Your own car, if you are in this convoy. */
    val myCarId: String? = null,
    /** True while your car is placed from the phone's GPS rather than simulated. */
    val myPositionFromGps: Boolean = false,
    /** Cars whose phones have gone quiet (tunnel, flat battery). Shown greyed, not counted as cut off. */
    val signalLostIds: Set<String> = emptySet(),
    /** For cars in [signalLostIds]: whole minutes since they were last heard from (absent if never). */
    val lastSeenMinutes: Map<String, Int> = emptyMap(),
    /** Also split the convoy when a gap takes longer than this to close. Null = distance only. */
    val maxGapSeconds: Double? = null,
    val phase: ConvoyPhase = ConvoyPhase.DRIVING,
    /** The gaps that were already too big (see [GapDetector.check]). */
    val brokenBefore: Set<String> = emptySet(),
    val meetingPointName: String = "Meeting point",
    /** Cars counted at the meeting point. */
    val checkedInIds: Set<String> = emptySet(),
    /** The organiser's car, which leads. */
    val leaderCarId: String? = null,
    val stops: List<Place> = emptyList(),
    /** True while this phone can't reach the convoy (sending failed). Cars stay where they were last seen. */
    val connectionLost: Boolean = false,
    /** Quick calls waiting to go out once the signal is back. */
    val queuedMessages: Int = 0,
    /** How the drive went; set once the convoy has ended (see [TripRecorder]). */
    val trip: TripSummary? = null,
    /** Police, hazards and the like reported by drivers in this convoy (see [RoadReports]). */
    val reports: List<RoadReport> = emptyList(),
    /** Pass-through points that shape a scenic route (see [ScenicRoutes]); directions go through them. */
    val via: List<LatLng> = emptyList(),
    /** How each car is drawn on the map (see [CarLook]), by car id. A car missing here is drawn as a badge. */
    val looks: Map<String, CarLook> = emptyMap(),
    /** Cars that have been crawling or stopped for a while (see [SlowTraffic]). */
    val slowCarIds: Set<String> = emptySet(),
    /** Cars that braked hard to a stop and haven't moved off since (see [SuddenStops]). */
    val suddenStops: List<SuddenStop> = emptyList(),
    /** Fixed speed cameras on the route, from OpenStreetMap (see [SpeedCameras]); empty until fetched. */
    val cameras: List<SpeedCamera> = emptyList(),
    /** The roads along the route with their speed limits (see [RoadSections]); empty until fetched. */
    val roads: List<RoadSection> = emptyList(),
    /** Petrol stations and rest stops you can turn into from the route (see [RoadStops]); empty until fetched. */
    val roadStops: List<RoadStop> = emptyList(),
    /** Your latest GPS position; null while your car isn't placed from it. Never leaves this phone from here. */
    val myFix: MyFix? = null,
    /** What other drivers said in the last few seconds (see [ConvoyCall]), oldest first. */
    val calls: List<ConvoyCall> = emptyList(),
    /** Set only on a car screen while no convoy has been started: what it says instead (see [CarIdle]). */
    val idleNote: String? = null,
    /** On a car screen: your next meet is close enough in time to start its convoy there. */
    val canStart: Boolean = false,
) {
    // Left out of the gap check: cars parked at the end, and cars we have no fresh position for.
    val status: GapStatus =
        if (phase != ConvoyPhase.DRIVING) {
            GapStatus.Together
        } else {
            GapDetector.check(
                cars.filter { it.metersAlongRoute < route.lengthMeters && it.id !in signalLostIds },
                maxGapMeters,
                maxGapSeconds,
                brokenBefore,
            )
        }

    /** For the next state's [brokenBefore]: which gaps are too big now. */
    internal val brokenNow: Set<String> get() = (status as? GapStatus.Spread)?.breaks.orEmpty()

    /** On a car screen with no convoy started; [hasNextMeet] when it shows your next meet. */
    val isIdle: Boolean get() = idleNote != null
    val hasNextMeet: Boolean get() = isIdle && route.lengthMeters > 0

    /** Why the convoy you just started didn't start (no signal, say), else null. */
    val startProblem: String? get() = messages.firstOrNull()?.takeIf { cars.isEmpty() && (isEnded || isIdle) }

    val isGathering: Boolean get() = phase == ConvoyPhase.GATHERING
    val isEnded: Boolean get() = phase == ConvoyPhase.ENDED

    /**
     * Your phone seems to be offline: sending failed, or on the road every other car (at least two)
     * went quiet at once, which is far likelier to be your signal than all of theirs.
     */
    val reconnecting: Boolean
        get() {
            if (isEnded) return false
            if (connectionLost) return true
            val others = cars.filter { it.id != myCarId }
            return phase == ConvoyPhase.DRIVING && others.size >= 2 && others.all { it.id in signalLostIds }
        }

    /** "Reconnecting… 2 calls waiting" for the banner, or null when connected. */
    val connectionNote: String?
        get() = when {
            !reconnecting -> null
            queuedMessages == 1 -> "No signal. Cars show where they were last seen; 1 call will send when you're back"
            queuedMessages > 1 -> "No signal. Cars show where they were last seen; $queuedMessages calls will send when you're back"
            else -> "No signal. Cars show where they were last seen until you're back online"
        }

    val arrived: List<Car> get() = cars.filter { it.metersAlongRoute >= route.lengthMeters }
    val allArrived: Boolean get() = cars.isNotEmpty() && arrived.size == cars.size

    val myCar: Car? get() = cars.firstOrNull { it.id == myCarId }
    val amLeader: Boolean get() = myCarId != null && myCarId == leaderCarId

    /** How far your car is from the destination, or null if you're not in the convoy. */
    val myRemainingMeters: Double? get() = myCar?.let { (route.lengthMeters - it.metersAlongRoute).coerceAtLeast(0.0) }

    // Plain values so the iPhone (Swift) and Android screens show the same words.
    val isTogether: Boolean get() = status is GapStatus.Together

    val cutOffIds: Set<String>
        get() = (status as? GapStatus.Spread)?.cutOff?.map { it.id }.orEmpty().toSet()

    /** "3 of 6 here" at the meeting point. */
    val headCount: String get() = "${checkedInIds.size} of ${cars.size} here"

    val statusTitle: String
        get() = if (idleNote != null) CarIdle.TITLE else when (phase) {
            ConvoyPhase.GATHERING -> "Gathering at $meetingPointName"
            ConvoyPhase.ENDED -> if (trip?.everyoneArrived == true) "Everyone made it" else "Convoy ended"
            ConvoyPhase.DRIVING -> when (val s = status) {
                GapStatus.Together -> if (allArrived) "Everyone's arrived" else "Convoy together"
                is GapStatus.Spread -> "${cars(s.cutOff.size)} cut off"
            }
        }

    val statusDetail: String
        get() = idleNote ?: when (phase) {
            ConvoyPhase.GATHERING -> headCount
            ConvoyPhase.ENDED -> "Location sharing is off"
            ConvoyPhase.DRIVING -> when (val s = status) {
                GapStatus.Together -> when {
                    allArrived -> if (cars.size == 1) "At $destinationName" else "All ${cars.size} cars at $destinationName"
                    arrived.isNotEmpty() -> "${arrived.size} of ${cars.size} at $destinationName"
                    signalLostIds.isNotEmpty() -> "${cars(signalLostIds.size)} lost signal"
                    cars.size <= 1 -> "${cars(cars.size)} on the road"
                    else -> orderLine ?: "${cars.size} cars, no big gaps"
                }
                is GapStatus.Spread ->
                    if (s.widest.behind.id == myCarId) "You're ${formatGap(s.widest)} behind ${s.widest.ahead.driver}"
                    else "${s.widest.behind.driver} is ${formatGap(s.widest)} behind ${if (s.widest.ahead.id == myCarId) "you" else s.widest.ahead.driver}"
            }
        }

    val tone: ConvoyTone
        get() = when {
            isIdle || isEnded || reconnecting -> ConvoyTone.QUIET
            isGathering -> ConvoyTone.WAITING
            isTogether -> ConvoyTone.TOGETHER
            else -> ConvoyTone.SPLIT
        }

    /** "3rd of 6", or null when you're only watching or alone. */
    val myPlace: String? get() = orderLine?.substringBefore(" · ")

    /** How the convoy is in two or three words, for a car's button: "Together", "1 cut off", "3 of 6 here". */
    val shortStatus: String
        get() = when {
            isIdle -> if (hasNextMeet) "Next meet" else "No convoy"
            isEnded -> "Ended"
            reconnecting -> "No signal"
            cars.isEmpty() -> "Joining"
            isGathering -> headCount
            status is GapStatus.Spread -> "${status.cutOff.size} cut off"
            allArrived -> "All arrived"
            else -> "Together"
        }

    /** The same with your place, naming nobody, for the car's arrival bar and the lock screen: "Together · 3rd of 6". */
    val lockLine: String
        get() = when {
            isIdle || isEnded -> statusTitle
            isGathering && !reconnecting && cars.isNotEmpty() -> "Gathering · $headCount"
            status is GapStatus.Spread && !reconnecting -> statusTitle
            shortStatus == "Together" -> listOfNotNull("Together", myPlace).joinToString(" · ")
            else -> shortStatus
        }

    /** What the leader should do right now, or null when nothing is needed (or the leader is the one behind). */
    val leaderPrompt: String?
        get() = (status as? GapStatus.Spread)?.takeIf { s -> s.cutOff.none { it.id == leaderCarId } }?.let { s ->
            "Slow down or pull over: ${cars(s.cutOff.size)} fell behind, ${s.widest.behind.driver} is ${roughDistance(s.widest.meters)} back"
        }

    /**
     * What *you* should do right now: if your car is behind a split, catch up; if you lead, wait.
     * Null when nothing is needed. The phone shows this; the car screens show it as an alert.
     */
    val myPrompt: String?
        get() {
            val s = status as? GapStatus.Spread ?: return null
            val me = myCarId ?: return null
            val mine = s.cutOff.firstOrNull { it.id == me }
            if (mine != null) {
                // The car to catch is the one in front of the break, which may be well ahead of the widest gap.
                val ahead = s.firstBreak.ahead
                return "You're ${roughDistance(ahead.metersAlongRoute - mine.metersAlongRoute)} behind ${ahead.driver}. Catch up safely"
            }
            return if (amLeader) leaderPrompt else null
        }

    /**
     * What to tell the driver now, most urgent first. The phones show the first, with a count of the
     * rest, so the map isn't buried under a stack of banners.
     */
    val driveNotes: List<DriveNote> get() = DriveNotes.of(this)

    /**
     * Your place in the convoy and who is around you: "3rd of 6 · Aisha 300 m ahead · Dev 1.2 km
     * behind". Null when you're only watching, or there's nobody to be ahead of or behind.
     */
    val orderLine: String?
        get() {
            if (phase != ConvoyPhase.DRIVING || allArrived) return null
            // Cars we can't place aren't counted: a guess about who is behind you is worse than none.
            val order = carsInOrder.filter { it.id == myCarId || it.id !in signalLostIds }
            val at = order.indexOfFirst { it.id == myCarId }
            if (at < 0 || order.size < 2) return null
            val me = order[at]
            fun away(other: Car, word: String): String {
                val meters = kotlin.math.abs(other.metersAlongRoute - me.metersAlongRoute)
                val name = DriveNotes.shortName(other.driver)
                // Close enough to see: a number that changes every second only draws the eye.
                return if (meters < IN_SIGHT_METERS) "$name just $word" else "$name ${roughDistance(meters)} $word"
            }
            return listOfNotNull(
                "${ordinal(at + 1)} of ${order.size}",
                order.getOrNull(at - 1)?.let { away(it, "ahead") },
                order.getOrNull(at + 1)?.let { away(it, "behind") },
            ).joinToString(" · ")
        }

    val destination: LatLng get() = route.points.last()

    /** Cars from the leader back. */
    val carsInOrder: List<Car> get() = cars.sortedByDescending { it.metersAlongRoute }

    // --- Drawing the convoy on a map (both phones draw the same pieces) ---

    /**
     * Where the map looks: halfway between the front and the back car, so a car that falls behind
     * stays in view. [viewSpanMeters] is how much road that is; the map zooms out to fit it.
     */
    val viewCenterMeters: Double
        get() {
            val order = carsInOrder
            if (order.isEmpty()) return 0.0
            return (order.first().metersAlongRoute + order.last().metersAlongRoute) / 2
        }

    val viewSpanMeters: Double
        get() {
            val order = carsInOrder
            if (order.size < 2) return 0.0
            return order.first().metersAlongRoute - order.last().metersAlongRoute
        }


    private val frontMeters: Double? get() = if (phase == ConvoyPhase.DRIVING) carsInOrder.firstOrNull()?.metersAlongRoute else null
    private val tailMeters: Double? get() = if (phase == ConvoyPhase.DRIVING) carsInOrder.lastOrNull()?.metersAlongRoute else null

    /** Road every car has driven: drawn faded. */
    val drivenLine: List<LatLng> get() = tailMeters?.let { route.slice(0.0, it) }.orEmpty()

    /** Road from the last car to the front car: the convoy itself, green when together, amber when spread. */
    val convoyLine: List<LatLng>
        get() {
            val tail = tailMeters ?: return emptyList()
            val front = frontMeters ?: return emptyList()
            return route.slice(tail, front)
        }

    /** Road still ahead of the front car (the whole route before setting off): drawn bright. */
    val aheadLine: List<LatLng> get() = frontMeters?.let { route.slice(it, route.lengthMeters) } ?: route.points

    /** The corners still ahead of the front car (all of them before setting off), each as a line: the maps draw kerbs on them. */
    val bendLines: List<List<LatLng>>
        get() {
            val from = frontMeters ?: 0.0
            return route.bends.filter { it.endMeters + KERB_RUN > from }
                .map { route.slice(maxOf(it.startMeters - KERB_RUN, from), it.endMeters + KERB_RUN) }
                .filter { it.size >= 2 }
        }

    /** The car at the back, marked "last" on the map. Null with fewer than two cars. */
    val tailCarId: String? get() = carsInOrder.takeIf { it.size >= 2 && !isGathering }?.last()?.id

    /** Which way [car] is pointing: along the road at its place on the route, in degrees from north. */
    fun headingOf(car: Car): Double = route.headingAt(car.metersAlongRoute)

    /** What the map writes under [car]: "You", or the driver's name, with "lead" or "last" for the ends of the convoy. */
    fun mapLabel(car: Car): String {
        val name = if (car.id == myCarId) "You" else car.driver
        if (car.id != myCarId && car.id in signalLostIds) return "$name · ${lastSeenText(car.id)}"
        if (car.offRoute != null) return "$name · off route"
        val role = when (car.id) {
            leaderCarId -> if ("leader" in car.driver) "" else " · lead"
            tailCarId -> " · last"
            else -> ""
        }
        return name + role
    }

    /** "no signal" for a minute, then "seen 3 min ago", for a car whose phone has gone quiet. */
    fun lastSeenText(carId: String): String {
        val minutes = lastSeenMinutes[carId] ?: return "no signal"
        return when {
            minutes < 1 -> "no signal"
            minutes < 60 -> "seen $minutes min ago"
            else -> "seen ${minutes / 60} h ago"
        }
    }

    /** True for a car drawn faded, where it was last seen: another car whose phone has gone quiet. */
    fun isFaded(carId: String): Boolean = carId != myCarId && carId in signalLostIds

    /**
     * One label per bunch of cars, so names don't pile on top of each other: cars within
     * [BUNCH_METERS] of the car in front of them share a label like "Aisha +2", naming you if
     * you're in the bunch, otherwise the front car. It hangs under the back car of the bunch, where
     * the road is clear of the other badges; the others get "". By car id.
     */
    val mapLabels: Map<String, String> by lazy { findMapLabels() } // once per state: the maps ask on every frame

    private fun findMapLabels(): Map<String, String> {
        val labels = HashMap<String, String>()
        val hidden = mapHiddenIds
        val bunch = ArrayList<Car>()
        fun finish() {
            if (bunch.isEmpty()) return
            val named = bunch.firstOrNull { it.id == myCarId } ?: bunch.first()
            bunch.forEach { labels[it.id] = "" }
            // On the back car the map still draws (a stacked car isn't drawn).
            labels[(bunch.lastOrNull { it.id !in hidden } ?: bunch.last()).id] = mapLabel(named) + if (bunch.size > 1) " +${bunch.size - 1}" else ""
            bunch.clear()
        }
        for (car in cars.sortedByDescending { it.metersAlongRoute }) {
            // A car without signal is labelled on its own, so "seen 3 min ago" always shows; so is
            // one off the route, which isn't drawn beside the others.
            if (isFaded(car.id) || car.offRoute != null) {
                labels[car.id] = mapLabel(car)
                continue
            }
            val last = bunch.lastOrNull()
            if (last != null && last.metersAlongRoute - car.metersAlongRoute > BUNCH_METERS) finish()
            bunch.add(car)
        }
        finish()
        return labels
    }

    /**
     * Cars practically on top of the car ahead (within [STACK_METERS], as at the meeting point)
     * that the map leaves out, so six cars in one car park draw as one badge labelled "+5", not a
     * pile of rings. Your car, and any car cut off or out of signal, is always drawn.
     */
    val mapHiddenIds: Set<String> by lazy { findMapHiddenIds() }

    private fun findMapHiddenIds(): Set<String> {
        val hidden = HashSet<String>()
        var shown: Car? = null
        val special = cutOffIds + signalLostIds + setOfNotNull(myCarId)
        for (car in cars.sortedByDescending { it.metersAlongRoute }) {
            val anchor = shown
            if (anchor != null && car.id !in special && car.offRoute == null && anchor.metersAlongRoute - car.metersAlongRoute <= STACK_METERS) {
                hidden += car.id
            } else {
                shown = car
            }
        }
        return hidden
    }

    /**
     * Arrows along the road ahead, for maps that can't space them along a line by themselves
     * (the iPhone's): one every 250 m or so, at most 60.
     */
    val aheadArrows: List<RouteArrow>
        get() {
            val from = frontMeters ?: 0.0
            val step = maxOf(250.0, (route.lengthMeters - from) / 60)
            return generateSequence(from + step / 2) { it + step }
                .takeWhile { it < route.lengthMeters - 50 }
                .map { RouteArrow(route.pointAt(it), route.headingAt(it)) }
                .toList()
        }

    /** The meeting point, each stop and the finish, for markers on the map. */
    val routeMarkers: List<RouteMarker>
        get() = if (isIdle && !hasNextMeet) emptyList() else routeMarkersFor(Place(meetingPointName, route.start), stops, Place(destinationName, destination))

    /** Route markers plus a pin for each road report, for the live convoy map. */
    val mapMarkers: List<RouteMarker>
        get() = routeMarkers + reports.map {
            RouteMarker("${it.kind.label}, reported by ${it.from}", route.pointAt(it.metersAlongRoute), it.kind.marker)
        } + cameras.map {
            RouteMarker("Speed camera" + it.maxspeedKmh?.let { k -> ", $k km/h" }.orEmpty(), it.location, MarkerKind.SPEED_CAMERA)
        } + pinnedRoadStops.map { RouteMarker(it.name, it.location, it.kind.marker) }

    /** The next few petrol stations and rest stops, except where the convoy is stopping anyway. */
    private val pinnedRoadStops: List<RoadStop>
        get() = roadStopsAhead.map { it.stop }.filter { s -> stops.none { distanceMeters(it.location, s.location) < RoadStops.SAME_METERS } }.take(RoadStops.PINS)

    /** Petrol stations and rest stops still ahead of you, nearest first. None while you're off the route. */
    val roadStopsAhead: List<RoadStopAhead>
        get() {
            if (phase != ConvoyPhase.DRIVING || roadStops.isEmpty() || myCar?.offRoute != null) return emptyList()
            val at = referenceMeters
            return roadStops.map { RoadStopAhead(it, it.metersAlongRoute - at) }.filter { it.metersAhead > RoadStops.TOO_CLOSE_METERS }
        }

    /** The next petrol station and the next rest stop, nearest first; empty when none is known. */
    val nextRoadStops: List<RoadStopAhead>
        get() {
            val ahead = roadStopsAhead
            return RoadStopKind.entries.mapNotNull { kind -> ahead.firstOrNull { it.stop.kind == kind } }.sortedBy { it.metersAhead }
        }

    /** "Petrol: Shell 3.2 km  ·  Rest stop: R&R Pagoh 14.5 km", in words; null when none is known. */
    val roadStopsLine: String?
        get() = nextRoadStops.joinToString("  ·  ") { it.words }.ifEmpty { null }

    /**
     * The first petrol station both you and the car that asked for fuel can still turn into, from where
     * you are.
     */
    internal fun fuelFor(carId: String): RoadStopAhead? {
        val asking = cars.firstOrNull { it.id == carId }?.metersAlongRoute ?: return null
        return roadStopsAhead.firstOrNull { it.stop.kind == RoadStopKind.FUEL && it.stop.metersAlongRoute - asking > RoadStops.TOO_CLOSE_METERS }
    }

    /**
     * The speed limit where you are and your speed, or null when either isn't known: you're watching,
     * off the route, out of GPS (a tunnel), or on a road whose limit nobody has mapped.
     */
    val speedSign: SpeedSign?
        get() {
            if (phase != ConvoyPhase.DRIVING || roads.isEmpty()) return null
            val me = myCar?.takeIf { it.id !in signalLostIds && it.metersAlongRoute < route.lengthMeters } ?: return null
            if (myPositionFromGps != (myFix != null)) return null
            if (myFix != null && myFix.metersOffRoute > RoadSections.ON_ROAD_METERS) return null
            val limit = RoadSections.at(roads, me.metersAlongRoute)?.limitKmh ?: return null
            return SpeedSign(limit, (myFix?.speedKmh ?: me.speedKmh).roundToInt())
        }

    /** The nearest report ahead of you (or of the leader, when you're only watching), within [RoadReports.WARN_METERS]. */
    val reportAhead: ReportAhead?
        get() {
            if (phase != ConvoyPhase.DRIVING) return null
            val at = referenceMeters
            return reports
                .map { ReportAhead(it, it.metersAlongRoute - at) }
                .filter { it.metersAhead > 30 && it.metersAhead <= RoadReports.WARN_METERS }
                .minByOrNull { it.metersAhead }
        }

    /**
     * The nearest convoy car ahead of you that is crawling or stopped (see [SlowTraffic]), from
     * [SlowTraffic.MIN_METERS] up to [SlowTraffic.warnMeters] for your speed. Only while you are still
     * moving: if you're slow too, you're already in it. Null when you're only watching.
     */
    val slowAhead: SlowAhead?
        get() {
            if (phase != ConvoyPhase.DRIVING || slowCarIds.isEmpty()) return null
            val me = myCar ?: return null
            if (me.speedKmh < SlowTraffic.MY_MIN_KMH) return null
            val slow = cars
                .filter { it.id != me.id && it.id in slowCarIds && it.id !in signalLostIds && it.metersAlongRoute < route.lengthMeters }
                .filter { car -> suddenStops.none { it.carId == car.id } } // already shown, in red
                .map { it to it.metersAlongRoute - me.metersAlongRoute }
                .filter { (_, ahead) -> ahead >= SlowTraffic.MIN_METERS && ahead <= SlowTraffic.warnMeters(me.speedKmh) }
                .sortedBy { it.second }
            val (car, ahead) = slow.firstOrNull() ?: return null
            return SlowAhead(car, ahead, slow.size - 1)
        }

    /**
     * The nearest car ahead of you that braked hard to a stop, as far ahead as [SlowTraffic.warnMeters]
     * for your speed. Shown whatever your own speed: you may be stopped at lights short of it.
     * Null when you're only watching.
     */
    val suddenStopAhead: SuddenStopAhead?
        get() {
            if (phase != ConvoyPhase.DRIVING || suddenStops.isEmpty()) return null
            val me = myCar ?: return null
            return suddenStops
                .filter { it.carId != me.id }
                .map { stop ->
                    // The warning can overtake the car's next position: at its old speed it's still shown driving on.
                    val at = cars.firstOrNull { it.id == stop.carId && it.speedKmh < SuddenStops.MOVING_AGAIN_KMH }?.metersAlongRoute ?: stop.metersAlongRoute
                    SuddenStopAhead(stop, at - me.metersAlongRoute)
                }
                .filter { it.metersAhead > 0 && it.metersAhead <= SlowTraffic.warnMeters(me.speedKmh) }
                .minByOrNull { it.metersAhead }
        }

    /**
     * The next speed camera ahead of you (or of the leader, when you're only watching), as far ahead
     * as [SpeedCameras.warnMeters] for that car's speed.
     */
    val cameraAhead: CameraAhead?
        get() {
            if (phase != ConvoyPhase.DRIVING || cameras.isEmpty()) return null
            val car = myCar ?: carsInOrder.firstOrNull() ?: return null
            return cameras
                .map { CameraAhead(it, it.metersAlongRoute - car.metersAlongRoute) }
                .filter { it.metersAhead > 20 && it.metersAhead <= SpeedCameras.warnMeters(car.speedKmh) }
                .minByOrNull { it.metersAhead }
        }

    // --- Handing the drive to Waze or Google Maps ---

    /** Where you are on the route: your car, or the leader's if you're only watching. */
    private val referenceMeters: Double
        get() = (myCar ?: carsInOrder.firstOrNull())?.metersAlongRoute ?: 0.0

    /**
     * Every stop and pass-through point with how far along the route it is. Taken in the order the
     * route was made through them, so on a road driven both ways each lands on the right leg.
     */
    private val placesAlong: List<Pair<NavPoint, Double>>
        get() {
            val points = (stops.map { NavPoint(it.location, false, it.name) } + via.map { NavPoint(it, true) }).toMutableList()
            val ordered = ScenicRoutes.orderedPlaces(route.points.first(), stops.map { it.location }, via, destination).drop(1).dropLast(1)
                .map { at -> points.first { it.location == at }.also { points.remove(it) } }
            return ordered.zip(route.alongInOrder(ordered.map { it.location }))
        }

    /** Stops still ahead of you, in route order. */
    val stopsAhead: List<Place>
        get() = placesAlong
            .mapNotNull { (point, along) -> stops.firstOrNull { !point.passThrough && it.location == point.location && it.name == point.name }?.let { it to along } }
            .filter { (_, along) -> along > referenceMeters + STOP_PASSED_METERS }
            .sortedBy { it.second }
            .map { it.first }

    /** Where to drive next: the meeting point while gathering, then each stop, then the finish. */
    val nextTargetName: String
        get() = if (isGathering) meetingPointName else stopsAhead.firstOrNull()?.name ?: destinationName
    val nextTarget: LatLng
        get() = if (isGathering) route.points.first() else stopsAhead.firstOrNull()?.location ?: destination

    /**
     * Google Maps directions through every stop and pass-through point still ahead, then the finish.
     * Google takes a handful of waypoints, so a long scenic route keeps the stops and an even spread
     * of its pass-through points.
     */
    val googleMapsUrl: String
        get() = if (isGathering) Handoff.googleMapsDirections(nextTarget, emptyList()) else Handoff.googleMapsDirections(destination, Handoff.fitWaypoints(navigationPoints.dropLast(1), Handoff.GOOGLE_MAX_WAYPOINTS))

    /** True when the route has pass-through points: Waze, which only takes a destination, won't follow it. */
    val isScenic: Boolean get() = via.isNotEmpty()
    val wazeUrl: String get() = Handoff.waze(nextTarget)

    /** Every place still to drive to, in order, for in-app turn-by-turn: the meeting point while
     *  gathering, then each stop still ahead and the finish. */
    val navigationTargets: List<LatLng> get() = navigationPoints.map { it.location }

    /**
     * The same, with the pass-through points still ahead in their place on the route, marked so
     * directions drive through them without announcing an arrival.
     */
    val navigationPoints: List<NavPoint>
        get() {
            if (isGathering) return listOf(NavPoint(route.points.first(), passThrough = false, name = meetingPointName))
            return placesAlong
                .filter { (_, along) -> along > referenceMeters + STOP_PASSED_METERS }
                .sortedBy { it.second }
                .map { it.first } + NavPoint(destination, passThrough = false, name = destinationName)
        }

    companion object {
        /** A stop this far behind you counts as passed. */
        const val STOP_PASSED_METERS = 100.0

        /** Closer than this, a car is "just ahead" or "just behind" you. */
        const val IN_SIGHT_METERS = 100.0

        /** Cars closer than this to the car in front share one name label on the map. */
        const val BUNCH_METERS = 60.0
        /** Closer than this to the car ahead, a car is drawn under it ([mapHiddenIds]). */
        const val STACK_METERS = 15.0
    }
}

/** Links that hand turn-by-turn directions to other apps. Shared so both phones build the same ones. */
object Handoff {
    fun googleMapsDirections(destination: LatLng, via: List<LatLng>): String {
        val waypoints = if (via.isEmpty()) "" else "&waypoints=" + via.joinToString("%7C") { coords(it) }
        return "https://www.google.com/maps/dir/?api=1&destination=${coords(destination)}$waypoints&travelmode=driving&dir_action=navigate"
    }

    /** Google Maps links take this many waypoints at most. */
    const val GOOGLE_MAX_WAYPOINTS = 9

    /** Up to [max] of [points], in order: every stop, then pass-through points spread evenly in what's left. */
    fun fitWaypoints(points: List<NavPoint>, max: Int): List<LatLng> {
        if (points.size <= max) return points.map { it.location }
        val stopCount = points.count { !it.passThrough }
        val room = (max - stopCount).coerceAtLeast(0)
        val vias = points.withIndex().filter { it.value.passThrough }
        val keptVias = if (room == 0) emptySet() else (0 until room).map { vias[(it + 1) * vias.size / (room + 1)].index }.toSet()
        return points.withIndex().filter { !it.value.passThrough || it.index in keptVias }.map { it.value.location }.take(max)
    }

    fun waze(to: LatLng): String = "https://waze.com/ul?ll=${coords(to)}&navigate=yes"

    private fun coords(p: LatLng) = "${p.lat},${p.lng}"
}

fun formatDistance(meters: Double): String {
    if (meters < 1000) return "${meters.toInt()} m"
    val tenths = (meters / 100).roundToInt()
    return "${tenths / 10}.${tenths % 10} km"
}

/** "1st", "2nd", "3rd", "11th". */
internal fun ordinal(n: Int): String = "$n" + when {
    n % 100 in 11..13 -> "th"
    n % 10 == 1 -> "st"
    n % 10 == 2 -> "nd"
    n % 10 == 3 -> "rd"
    else -> "th"
}

/** "1.3 km (about 1 min)", "750 m (about 40 s)", or only the distance when both cars are crawling or stopped. */
fun formatGap(gap: Gap): String {
    if (!gap.hasTime) return roughDistance(gap.meters)
    val tens = (gap.seconds / 10).roundToInt().coerceAtLeast(1) * 10
    val time = if (tens < 60) "$tens s" else "${(gap.seconds / 60).roundToInt().coerceAtLeast(1)} min"
    return "${roughDistance(gap.meters)} (about $time)"
}

/** To the nearest 50 m under a km, so a gap on the screen doesn't change with every metre: "750 m", "1.3 km". */
internal fun roughDistance(meters: Double): String = TurnByTurnText.distance((meters / 50).roundToInt() * 50.0)

/** "1 car", "3 cars". */
internal fun cars(n: Int): String = if (n == 1) "1 car" else "$n cars"

enum class MarkerKind { MEETING_POINT, FUEL, STOP, FINISH, POLICE, HAZARD, ACCIDENT, ROADWORKS, SPEED_CAMERA, ROAD_FUEL, ROAD_REST }

/** A place on the route the maps mark with an icon: a pin, a fuel pump, a flag. */
data class RouteMarker(val name: String, val location: LatLng, val kind: MarkerKind) {
    /** Drawn smaller: something you may want on the way, not where the convoy is going. */
    val isSmall: Boolean get() = kind == MarkerKind.ROAD_FUEL || kind == MarkerKind.ROAD_REST
}

fun routeMarkersFor(meetingPoint: Place, stops: List<Place>, finish: Place): List<RouteMarker> =
    listOf(RouteMarker(meetingPoint.name, meetingPoint.location, MarkerKind.MEETING_POINT)) +
        stops.map { RouteMarker(it.name, it.location, if (looksLikeFuel(it.name)) MarkerKind.FUEL else MarkerKind.STOP) } +
        RouteMarker(finish.name, finish.location, MarkerKind.FINISH)

private val FUEL_WORDS = listOf("fuel", "petrol", "esso", "shell", "caltex", "spc", "sinopec", "gas station", "petronas")

internal fun looksLikeFuel(name: String): Boolean = name.lowercase().let { n -> FUEL_WORDS.any { it in n } }

/** A place directions go to: a stop or the finish, or a [passThrough] point the route only drives through. */
/** A place directions drive to. [name] is the meeting point, stop or finish it is; empty for a pass-through point. */
data class NavPoint(val location: LatLng, val passThrough: Boolean, val name: String = "")

/** A direction arrow on the route: where, and which way it points (degrees from north). */
data class RouteArrow(val location: LatLng, val heading: Double)
