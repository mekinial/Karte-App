package com.example.regroup.core

import kotlin.math.roundToInt

data class Car(
    val id: String,
    val driver: String,
    val metersAlongRoute: Double,
    val speedKmh: Double,
)

/** The distance between two cars that follow each other on the route. */
data class Gap(val ahead: Car, val behind: Car, val meters: Double)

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
    fun check(cars: List<Car>, maxGapMeters: Double): RegroupStatus {
        if (cars.size < 2) return RegroupStatus.Together
        val ordered = cars.sortedByDescending { it.metersAlongRoute }
        val gaps = ordered.zipWithNext { ahead, behind ->
            Gap(ahead, behind, ahead.metersAlongRoute - behind.metersAlongRoute)
        }
        val firstBreak = gaps.indexOfFirst { it.meters > maxGapMeters }
        if (firstBreak < 0) return RegroupStatus.Together
        return RegroupStatus.Spread(
            widest = gaps.maxBy { it.meters },
            cutOff = ordered.drop(firstBreak + 1),
        )
    }
}

data class ConvoyState(
    val route: Route,
    val cars: List<Car>,
    val maxGapMeters: Double,
    val messages: List<String> = emptyList(),
) {
    val status: RegroupStatus = RegroupDetector.check(cars, maxGapMeters)

    // Plain values so the iPhone (Swift) and Android screens show the same words.
    val isTogether: Boolean get() = status is RegroupStatus.Together

    val cutOffIds: Set<String>
        get() = (status as? RegroupStatus.Spread)?.cutOff?.map { it.id }.orEmpty().toSet()

    val statusTitle: String
        get() = when (val s = status) {
            RegroupStatus.Together -> "Convoy together"
            is RegroupStatus.Spread -> "${s.cutOff.size} car(s) cut off"
        }

    val statusDetail: String
        get() = when (val s = status) {
            RegroupStatus.Together -> "${cars.size} cars, no big gaps"
            is RegroupStatus.Spread ->
                "${s.widest.behind.driver} is ${formatDistance(s.widest.meters)} behind ${s.widest.ahead.driver}"
        }

    val destination: LatLng get() = route.points.last()

    /** Cars from the leader back. */
    val carsInOrder: List<Car> get() = cars.sortedByDescending { it.metersAlongRoute }
}

fun formatDistance(meters: Double): String {
    if (meters < 1000) return "${meters.toInt()} m"
    val tenths = (meters / 100).roundToInt()
    return "${tenths / 10}.${tenths % 10} km"
}
