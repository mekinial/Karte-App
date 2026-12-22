package com.mekinial.karte.core

/**
 * Decides when this phone sends its position to the convoy, so a long drive uses less battery
 * and mobile data. Sends often when it matters (the convoy is spread, someone has gone quiet),
 * less when everyone is together, and only a heartbeat when the car is stopped. The heartbeat
 * stays well under the 45 s after which other phones show a car as "signal lost". A big convoy sends
 * a little less often: every position reaches every car, and too many at once would cut everyone off.
 */
class SendPacer {
    private var lastSentAt: Long? = null
    private var lastSentFrom: LatLng? = null
    private var lastSentStopped = false

    /** True when this fix should go out now. Call [sent] after sending it. */
    fun shouldSend(now: Long, position: LatLng, speedKmh: Double, state: ConvoyState): Boolean {
        val at = lastSentAt ?: return true
        val from = lastSentFrom ?: return true
        val since = now - at
        if (distanceMeters(from, position) >= FAR_METERS) return since >= crowdMs(state.cars.size)
        // It has just stopped, and the others don't know yet: they'd see it drive on until the next heartbeat.
        val speed = if (lastSentStopped) speedKmh else speedKmh.coerceAtLeast(STOPPED_KMH)
        return since >= intervalMs(state, speed)
    }

    /**
     * True when nothing has gone out for [STOPPED_MS]. A parked phone gets no new GPS fixes, so
     * without this heartbeat the others would soon see it as "signal lost".
     */
    fun heartbeatDue(now: Long, cars: Int): Boolean = lastSentAt?.let { now - it >= maxOf(STOPPED_MS, crowdMs(cars)) } ?: false

    fun sent(now: Long, position: LatLng, speedKmh: Double) {
        lastSentAt = now
        lastSentFrom = position
        lastSentStopped = speedKmh < STOPPED_KMH
    }

    companion object {
        /** Moved this far since the last send: send now, whatever the interval (but see [crowdMs]). */
        const val FAR_METERS = 150.0
        const val URGENT_MS = 2_000L
        const val NORMAL_MS = 4_000L
        const val GATHERING_MS = 10_000L
        const val STOPPED_MS = 20_000L
        const val STOPPED_KMH = 5.0

        private const val CROWD_MAX_MS = 30_000L

        /** What all the convoy's phones together may send and receive in a second; the backend allows 100. */
        private const val MESSAGES_PER_SECOND = 60

        /**
         * The least time between two sends in a convoy of [cars]: each send reaches every car, so the
         * messages grow with the square of the convoy. Under 2 s up to 10 cars; 6.7 s for 20,
         * and never more than [CROWD_MAX_MS] (50 cars, the most a meet takes: 83 messages a second).
         */
        fun crowdMs(cars: Int): Long = (cars * cars * 1_000L / MESSAGES_PER_SECOND).coerceAtMost(CROWD_MAX_MS)

        fun intervalMs(state: ConvoyState, speedKmh: Double): Long = maxOf(usualMs(state, speedKmh), crowdMs(state.cars.size))

        private fun usualMs(state: ConvoyState, speedKmh: Double): Long = when {
            state.isGathering -> GATHERING_MS
            state.status is GapStatus.Spread || state.signalLostIds.isNotEmpty() -> URGENT_MS
            speedKmh < STOPPED_KMH -> STOPPED_MS
            else -> NORMAL_MS
        }

        /**
         * How often the phone's GPS needs a fix (ms). The GPS is the biggest battery cost, so it
         * slows down while gathering or stopped. On the road it's every second: with one every two, up to
         * a third of real emergency stops aren't seen as sudden (see [SuddenStopDetector]).
         */
        fun gpsIntervalMs(state: ConvoyState, speedKmh: Double): Long = when {
            state.isEnded -> 10_000L
            state.isGathering -> 5_000L
            speedKmh < STOPPED_KMH -> 5_000L
            else -> 1_000L
        }
    }
}
