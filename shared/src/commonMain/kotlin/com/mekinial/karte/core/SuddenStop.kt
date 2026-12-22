package com.mekinial.karte.core

/**
 * A car that braked very hard and ended up almost stopped: likely a crash, an animal or debris,
 * maybe round a blind corner. Its own phone spots it from its GPS speed and tells the convoy at
 * once, without waiting for its next position update, so the cars behind are warned in a few
 * seconds (see [SuddenStopDetector]). It is cleared once that car is moving again, or after
 * [SuddenStops.LIFETIME_MS].
 */
data class SuddenStop(
    val carId: String,
    val from: String,
    val metersAlongRoute: Double,
    val atEpochMs: Long,
)

/** What the screens show about a sudden stop ahead of you. */
data class SuddenStopAhead(val stop: SuddenStop, val metersAhead: Double) {
    /** "⚠️ Aisha stopped suddenly, 800 m ahead" */
    val text: String
        get() = "⚠️ ${stop.from.removeSuffix(" (leader)")} stopped suddenly, ${where}"

    private val where: String
        get() = when {
            metersAhead < 50 -> "just ahead"
            metersAhead < 1000 -> "${formatDistance((metersAhead / 50).toInt() * 50.0)} ahead"
            else -> "${formatDistance(metersAhead)} ahead"
        }
}

object SuddenStops {
    /** A sudden stop is forgotten after this long, even if the car hasn't moved since. */
    const val LIFETIME_MS = 5 * 60_000L
    /** Once the stopped car is doing this again, it's on its way and the warning goes. */
    const val MOVING_AGAIN_KMH = 30.0
    /** The stop message can arrive before the car's next position; until then its old speed is ignored. */
    const val GRACE_MS = 10_000L

    private const val SEPARATOR = "|"

    /** Message text: readable as a note on its own, with the place after it. */
    fun encode(metersAlongRoute: Double): String = "⚠️ Stopped suddenly$SEPARATOR${metersAlongRoute.toLong()}"

    /** The note shown in the message list. */
    fun note(text: String): String = text.substringBefore(SEPARATOR)

    fun decode(carId: String, from: String, text: String, atEpochMs: Long): SuddenStop? {
        if (carId.isEmpty()) return null
        val meters = text.substringAfter(SEPARATOR, "").toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 } ?: return null
        return SuddenStop(carId, from, meters, atEpochMs)
    }

    /** Adds [stop], replacing an older one from the same car. */
    fun add(stops: List<SuddenStop>, stop: SuddenStop): List<SuddenStop> = stops.filterNot { it.carId == stop.carId } + stop

    /** Drops stops that are too old, or whose car is moving again. */
    fun prune(stops: List<SuddenStop>, now: Long, cars: List<Car>): List<SuddenStop> =
        stops.filter { s ->
            val age = now - s.atEpochMs
            age < LIFETIME_MS &&
                (age < GRACE_MS || (cars.firstOrNull { it.id == s.carId }?.speedKmh ?: 0.0) < MOVING_AGAIN_KMH)
        }
}

/**
 * Spots a sudden stop from this phone's GPS speeds: the car was doing [FROM_KMH] or more, is now
 * under [STOPPED_KMH], and lost the speed at [DECEL_MS2] or more. An emergency stop is 7 or so, and
 * reads as less because GPS speeds lag; firm braking for a red light is under 3.
 *
 * Braking hard for a corner, even a hairpin, doesn't end under [STOPPED_KMH], so spirited driving
 * doesn't set it off. GPS speeds are averages over a second or two, which blurs a hard stop, so
 * the speed it compares with is any in the last [WINDOW_MS]. After one alert it waits until the car
 * is doing [REARM_KMH] again before it can fire again.
 */
class SuddenStopDetector {
    private val recent = ArrayDeque<Pair<Long, Double>>()
    private var armed = true

    /** True when this speed reading completes a sudden stop. */
    fun update(now: Long, speedKmh: Double): Boolean {
        recent.addLast(now to speedKmh)
        while (recent.first().first < now - WINDOW_MS) recent.removeFirst()
        if (speedKmh >= REARM_KMH) armed = true
        if (!armed || speedKmh >= STOPPED_KMH) return false
        val hard = recent.any { (t, s) ->
            t < now && s >= FROM_KMH && (s - speedKmh) / 3.6 / ((now - t) / 1000.0) >= DECEL_MS2
        }
        if (hard) armed = false
        return hard
    }

    companion object {
        const val FROM_KMH = 50.0
        const val STOPPED_KMH = 10.0
        const val DECEL_MS2 = 3.5
        const val WINDOW_MS = 8_000L
        const val REARM_KMH = 30.0
    }
}
