package com.example.regroup.core

import kotlin.math.max
import kotlin.math.roundToInt

data class Car(
    val id: String,
    val driver: String,
    val metersAlongRoute: Double,
    val speedKmh: Double,
)

/**
 * The distance between two cars that follow each other on the route, and roughly how long
 * the car behind needs to cover it at the speed the car in front is driving.
 */
data class Gap(val ahead: Car, val behind: Car, val meters: Double) {
    val seconds: Double get() = meters / (max(ahead.speedKmh, MIN_SPEED_KMH) / 3.6)

    companion object {
        /** Stops a slow or parked car ahead from turning a short gap into a huge time. */
        const val MIN_SPEED_KMH = 20.0
    }
}

sealed interface RegroupStatus {
    /** Every car is within the allowed gap of the car in front. */
    data object Together : RegroupStatus

    /**
     * The convoy has split. [cutOff] are the cars behind the first gap that is too big,
     * and [widest] is the biggest gap in the convoy.
     */
    data class Spread(val widest: Gap, val cutOff: List<Car>) : RegroupStatus
}

object RegroupDetector {
    /**
     * A gap is too big when it is longer than [maxGapMeters], or, when [maxGapSeconds] is set,
     * when it would take longer than that to close (useful in town, where 600 m can be 2 minutes).
     */
    fun check(cars: List<Car>, maxGapMeters: Double, maxGapSeconds: Double? = null): RegroupStatus {
        if (cars.size < 2) return RegroupStatus.Together
        val ordered = cars.sortedByDescending { it.metersAlongRoute }
        val gaps = ordered.zipWithNext { ahead, behind ->
            Gap(ahead, behind, ahead.metersAlongRoute - behind.metersAlongRoute)
        }
        val firstBreak = gaps.indexOfFirst {
            it.meters > maxGapMeters || (maxGapSeconds != null && it.seconds > maxGapSeconds)
        }
        if (firstBreak < 0) return RegroupStatus.Together
        return RegroupStatus.Spread(
            widest = gaps.maxBy { it.meters },
            cutOff = ordered.drop(firstBreak + 1),
        )
    }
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
    /** Also split the convoy when a gap takes longer than this to close. Null = distance only. */
    val maxGapSeconds: Double? = null,
    val phase: ConvoyPhase = ConvoyPhase.DRIVING,
    val meetingPointName: String = "Meeting point",
    /** Cars counted at the meeting point. */
    val checkedInIds: Set<String> = emptySet(),
    /** The organiser's car, which leads. */
    val leaderCarId: String? = null,
    val stops: List<Place> = emptyList(),
) {
    // Left out of the gap check: cars parked at the end, and cars we have no fresh position for.
    val status: RegroupStatus =
        if (phase != ConvoyPhase.DRIVING) {
            RegroupStatus.Together
        } else {
            RegroupDetector.check(
                cars.filter { it.metersAlongRoute < route.lengthMeters && it.id !in signalLostIds },
                maxGapMeters,
                maxGapSeconds,
            )
        }

    val isGathering: Boolean get() = phase == ConvoyPhase.GATHERING
    val isEnded: Boolean get() = phase == ConvoyPhase.ENDED

    val arrived: List<Car> get() = cars.filter { it.metersAlongRoute >= route.lengthMeters }
    val allArrived: Boolean get() = cars.isNotEmpty() && arrived.size == cars.size

    val myCar: Car? get() = cars.firstOrNull { it.id == myCarId }
    val amLeader: Boolean get() = myCarId != null && myCarId == leaderCarId

    /** How far your car is from the destination, or null if you're not in the convoy. */
    val myRemainingMeters: Double? get() = myCar?.let { (route.lengthMeters - it.metersAlongRoute).coerceAtLeast(0.0) }

    // Plain values so the iPhone (Swift) and Android screens show the same words.
    val isTogether: Boolean get() = status is RegroupStatus.Together

    val cutOffIds: Set<String>
        get() = (status as? RegroupStatus.Spread)?.cutOff?.map { it.id }.orEmpty().toSet()

    /** "3 of 6 here" at the meeting point. */
    val headCount: String get() = "${checkedInIds.size} of ${cars.size} here"

    val statusTitle: String
        get() = when (phase) {
            ConvoyPhase.GATHERING -> "Gathering at $meetingPointName"
            ConvoyPhase.ENDED -> "Convoy ended"
            ConvoyPhase.DRIVING -> when (val s = status) {
                RegroupStatus.Together -> if (allArrived) "Everyone's arrived" else "Convoy together"
                is RegroupStatus.Spread -> "${cars(s.cutOff.size)} cut off"
            }
        }

    val statusDetail: String
        get() = when (phase) {
            ConvoyPhase.GATHERING -> headCount
            ConvoyPhase.ENDED -> "Location sharing is off"
            ConvoyPhase.DRIVING -> when (val s = status) {
                RegroupStatus.Together -> when {
                    allArrived -> "All ${cars.size} cars at $destinationName"
                    arrived.isNotEmpty() -> "${arrived.size} of ${cars.size} at $destinationName"
                    signalLostIds.isNotEmpty() -> "${cars(signalLostIds.size)} lost signal"
                    else -> "${cars.size} cars, no big gaps"
                }
                is RegroupStatus.Spread ->
                    "${s.widest.behind.driver} is ${formatGap(s.widest)} behind ${s.widest.ahead.driver}"
            }
        }

    /** What the leader should do right now, or null when nothing is needed (or the leader is the one behind). */
    val leaderPrompt: String?
        get() = (status as? RegroupStatus.Spread)?.takeIf { s -> s.cutOff.none { it.id == leaderCarId } }?.let { s ->
            "Slow down or pull over: ${cars(s.cutOff.size)} fell behind, ${s.widest.behind.driver} is ${formatDistance(s.widest.meters)} back"
        }

    /**
     * What *you* should do right now: if your car is behind a split, catch up; if you lead, wait.
     * Null when nothing is needed. The phone shows this; the car screens show it as an alert.
     */
    val myPrompt: String?
        get() {
            val s = status as? RegroupStatus.Spread ?: return null
            val me = myCarId ?: return null
            if (s.cutOff.any { it.id == me }) {
                val ahead = s.widest.ahead.driver
                return "You're ${formatDistance(s.widest.meters)} behind $ahead. Catch up safely, or tap Regroup to ask them to wait"
            }
            return if (amLeader) leaderPrompt else null
        }

    val destination: LatLng get() = route.points.last()

    /** Cars from the leader back. */
    val carsInOrder: List<Car> get() = cars.sortedByDescending { it.metersAlongRoute }

    // --- Handing the drive to Waze or Google Maps ---

    /** Where you are on the route: your car, or the leader's if you're only watching. */
    private val referenceMeters: Double
        get() = (myCar ?: carsInOrder.firstOrNull())?.metersAlongRoute ?: 0.0

    /** Stops still ahead of you, in route order. */
    val stopsAhead: List<Place>
        get() = stops
            .map { it to route.project(it.location).metersAlong }
            .filter { (_, along) -> along > referenceMeters + STOP_PASSED_METERS }
            .sortedBy { it.second }
            .map { it.first }

    /** Where to drive next: the meeting point while gathering, then each stop, then the finish. */
    val nextTargetName: String
        get() = if (isGathering) meetingPointName else stopsAhead.firstOrNull()?.name ?: destinationName
    val nextTarget: LatLng
        get() = if (isGathering) route.points.first() else stopsAhead.firstOrNull()?.location ?: destination

    /** Google Maps directions through every stop still ahead, then the finish. */
    val googleMapsUrl: String get() = Handoff.googleMapsDirections(destination, stopsAhead.map { it.location })
    val wazeUrl: String get() = Handoff.waze(nextTarget)

    /** Every place still to drive to, in order, for in-app turn-by-turn: the meeting point while
     *  gathering, then each stop still ahead and the finish. */
    val navigationTargets: List<LatLng>
        get() = if (isGathering) listOf(route.points.first()) else stopsAhead.map { it.location } + destination

    companion object {
        /** A stop this far behind you counts as passed. */
        const val STOP_PASSED_METERS = 100.0
    }
}

/** Links that hand turn-by-turn directions to other apps. Shared so both phones build the same ones. */
object Handoff {
    fun googleMapsDirections(destination: LatLng, via: List<LatLng>): String {
        val waypoints = if (via.isEmpty()) "" else "&waypoints=" + via.joinToString("%7C") { coords(it) }
        return "https://www.google.com/maps/dir/?api=1&destination=${coords(destination)}$waypoints&travelmode=driving&dir_action=navigate"
    }

    fun waze(to: LatLng): String = "https://waze.com/ul?ll=${coords(to)}&navigate=yes"

    private fun coords(p: LatLng) = "${p.lat},${p.lng}"
}

fun formatDistance(meters: Double): String {
    if (meters < 1000) return "${meters.toInt()} m"
    val tenths = (meters / 100).roundToInt()
    return "${tenths / 10}.${tenths % 10} km"
}

/** "1.3 km (about 1 min)". */
fun formatGap(gap: Gap): String {
    val s = gap.seconds
    val time = if (s < 60) "${s.roundToInt()} s" else "${(s / 60).roundToInt()} min"
    return "${formatDistance(gap.meters)} (about $time)"
}

/** "1 car", "3 cars". */
internal fun cars(n: Int): String = if (n == 1) "1 car" else "$n cars"
