package com.mekinial.karte.core

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A convoy car stopped or crawling up the road, worked out from the convoy itself: every car
 * already shares its speed, so the cars behind are told before they come round the corner onto
 * it. No traffic service is asked. It may be a queue, a crash, or a photo stop; the note says only
 * what is known ("Aisha has stopped 1.2 km ahead").
 *
 * When a car counts as slow:
 * - after [SUDDEN_CONFIRM_MS] under [SLOW_KMH] if it was doing [FAST_KMH] or more within
 *   [SUDDEN_MS] before: braking hard from speed and staying slow is a queue or an incident. The
 *   short wait is for hairpins, which can take a quick car under [SLOW_KMH] for a few seconds;
 * - otherwise once it has been under [SLOW_KMH] for [SLOW_FOR_MS], so a stop at lights in town
 *   doesn't set it off.
 *
 * How far ahead you're told depends on your speed: anything you'd reach within [WARN_SECONDS],
 * and never less than [WARN_METERS]. At 70 km/h that's 3 km; at 200 km/h about 6.7 km.
 */
object SlowTraffic {
    /** Slower than this, a car is crawling. */
    const val SLOW_KMH = 20.0
    /** Slower than this, it has stopped. */
    const val STOPPED_KMH = 5.0
    /** In town, a car must be slow this long before the cars behind are told. */
    const val SLOW_FOR_MS = 45_000L
    /** A car that was doing this or more… */
    const val FAST_KMH = 80.0
    /** …this recently before it went slow… */
    const val SUDDEN_MS = 30_000L
    /** …counts as slow once it has stayed slow this long (longer than a hairpin). */
    const val SUDDEN_CONFIRM_MS = 8_000L
    /** Closer than this, you can see it for yourself. */
    const val MIN_METERS = 150.0
    /** Tell you about anything you'd reach within this long at your speed… */
    const val WARN_SECONDS = 120.0
    /** …and anything this close, however slowly you're going. */
    const val WARN_METERS = 3000.0
    /** You're told only while you're moving at this speed or more; slower, you're already in it. */
    const val MY_MIN_KMH = 30.0

    /** How far ahead to warn when you're doing [speedKmh]. */
    fun warnMeters(speedKmh: Double): Double = max(WARN_METERS, speedKmh / 3.6 * WARN_SECONDS)

    /** What one phone remembers about each car's speed, by car id: when it was last fast, and since when it's been slow. */
    data class Watch(val lastFastAt: Map<String, Long> = emptyMap(), val slowSince: Map<String, Long> = emptyMap())

    /** [watch] after a new [speedKmh] for [carId] at [now]. */
    fun track(watch: Watch, carId: String, speedKmh: Double, now: Long): Watch {
        val fast = if (speedKmh >= FAST_KMH) watch.lastFastAt + (carId to now) else watch.lastFastAt
        val slow = when {
            speedKmh >= SLOW_KMH -> watch.slowSince - carId
            carId in watch.slowSince -> watch.slowSince
            // Braked hard from speed: it counts after a short wait instead of the long one.
            fast[carId]?.let { now - it <= SUDDEN_MS } == true -> watch.slowSince + (carId to now - SLOW_FOR_MS + SUDDEN_CONFIRM_MS)
            else -> watch.slowSince + (carId to now)
        }
        return Watch(fast, slow)
    }

    /** The cars slow for long enough (or suddenly enough) to tell the others about. */
    /** [watch] without [carId] (a car that left the convoy). */
    fun forget(watch: Watch, carId: String): Watch = Watch(watch.lastFastAt - carId, watch.slowSince - carId)

    fun slowIds(watch: Watch, now: Long): Set<String> =
        watch.slowSince.filterValues { now - it >= SLOW_FOR_MS }.keys
}

/** What the screens show about a slow car ahead of you: the nearest one, and how many more. */
data class SlowAhead(val car: Car, val metersAhead: Double, val others: Int) {
    /** "🐢 Aisha is down to 12 km/h, 1.2 km ahead" */
    val text: String
        get() {
            val name = car.driver.removeSuffix(" (leader)")
            val stopped = car.speedKmh < SlowTraffic.STOPPED_KMH
            val who = when (others) {
                0 -> name
                1 -> "$name and 1 other"
                else -> "$name and $others others"
            }
            val what = when {
                stopped && others == 0 -> "has stopped"
                stopped -> "have stopped"
                others == 0 -> "is down to ${car.speedKmh.roundToInt()} km/h"
                else -> "are down to about ${car.speedKmh.roundToInt()} km/h"
            }
            return "🐢 $who $what, ${formatDistance(rounded)} ahead"
        }

    /** To the nearest 50 m under a km, so the note doesn't flicker with every metre. */
    private val rounded: Double get() = if (metersAhead < 1000) (metersAhead / 50).toInt() * 50.0 else metersAhead
}
