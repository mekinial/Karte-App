package com.example.regroup.core

import kotlin.math.roundToInt

/**
 * How the drive went, shown when the convoy ends: the last thing drivers see, and the recap an
 * organiser can share. Built by [TripRecorder] from the states the convoy went through.
 */
data class TripSummary(
    val meters: Double,
    val minutes: Int,
    val cars: Int,
    val arrived: Int,
    /** How many times the convoy split and had to regroup. */
    val regroups: Int,
    val destinationName: String,
) {
    val everyoneArrived: Boolean get() = cars > 0 && arrived == cars

    /** "Everyone made it to Woodlands waterfront" */
    val headline: String
        get() = when {
            everyoneArrived -> "Everyone made it to $destinationName"
            arrived > 0 -> "$arrived of $cars cars made it to $destinationName"
            else -> "Drive ended before $destinationName"
        }

    /** "Never split up" / "Split up twice" */
    val regroupLine: String
        get() = when (regroups) {
            0 -> "Never split up"
            1 -> "Split up once"
            2 -> "Split up twice"
            else -> "Split up $regroups times"
        }

    // Each figure and its label, as plain strings, so Swift and Compose draw the same tiles.
    val distanceValue: String get() = if (meters < 1000) "${meters.roundToInt()} m" else "${(meters / 100).roundToInt() / 10.0} km"
    val durationValue: String
        get() = if (minutes < 1) "<1 min" else if (minutes < 60) "$minutes min" else "${minutes / 60} h ${(minutes % 60).toString().padStart(2, '0')}"
    val carsValue: String get() = "$cars"
    val regroupsValue: String get() = "$regroups"
}

/**
 * Watches the convoy's states and keeps the figures for its [TripSummary]: when it set off, how far
 * the front car got, how many times it split. [record] returns each state with the summary attached
 * once the convoy has ended.
 */
class TripRecorder(private val clock: () -> Long) {
    private var startedAt: Long? = null
    private var endedAt: Long? = null
    private var furthest = 0.0
    private var regroups = 0
    private var wasSpread = false
    private var maxCars = 0

    fun reset() {
        startedAt = null
        endedAt = null
        furthest = 0.0
        regroups = 0
        wasSpread = false
        maxCars = 0
    }

    fun record(s: ConvoyState): ConvoyState {
        if (s.phase == ConvoyPhase.DRIVING) {
            if (startedAt == null) startedAt = clock()
            furthest = maxOf(furthest, s.carsInOrder.firstOrNull()?.metersAlongRoute ?: 0.0)
            maxCars = maxOf(maxCars, s.cars.size)
            val spread = !s.isTogether
            if (spread && !wasSpread) regroups++
            wasSpread = spread
        }
        if (!s.isEnded) return s
        val start = startedAt ?: return s // ended before setting off: nothing to sum up
        // Where the cars were when it ended counts too (the last stretch to the finish).
        furthest = maxOf(furthest, s.carsInOrder.firstOrNull()?.metersAlongRoute ?: 0.0)
        val end = endedAt ?: clock().also { endedAt = it }
        return s.copy(
            trip = TripSummary(
                meters = furthest.coerceAtMost(s.route.lengthMeters),
                minutes = ((end - start) / 60_000).toInt(),
                cars = maxOf(maxCars, s.cars.size),
                arrived = s.arrived.size,
                regroups = regroups,
                destinationName = s.destinationName,
            ),
        )
    }
}
