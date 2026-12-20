package com.mekinial.karte.core

/**
 * Which GPS fixes are good enough to send to the convoy. A rough fix (between tall buildings, or
 * from mobile masts only) or an old one (the phone's last known place, maybe from hours ago) would
 * show a car where it isn't, and its jump would read as a burst of speed and then a sudden stop.
 */
object GpsFix {
    /** A fix this rough or rougher is dropped (metres, the phone's own accuracy estimate). */
    const val MAX_ACCURACY_METERS = 75.0
    /** A fix older than this is dropped. */
    const val MAX_AGE_MS = 15_000L
    /** While the GPS gave a fix this recently, rougher fixes from mobile masts are dropped (Android). */
    const val PREFER_GPS_MS = 10_000L

    /** [accuracyMeters] is negative when the phone gave none (iPhone: check its own invalid fixes first). */
    fun usable(accuracyMeters: Double, ageMs: Long): Boolean =
        accuracyMeters <= MAX_ACCURACY_METERS && ageMs <= MAX_AGE_MS
}
