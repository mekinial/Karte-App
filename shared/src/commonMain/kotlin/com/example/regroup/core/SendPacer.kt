package com.example.regroup.core

/**
 * Decides when this phone sends its position to the convoy, so a long drive uses less battery
 * and mobile data. Sends often when it matters (the convoy is spread, someone has gone quiet),
 * less when everyone is together, and only a heartbeat when the car is stopped. The heartbeat
 * stays well under the 45 s after which other phones show a car as "signal lost".
 */
class SendPacer {
    private var lastSentAt: Long? = null
    private var lastSentFrom: LatLng? = null

    /** True when this fix should go out now. Call [sent] after sending it. */
    fun shouldSend(now: Long, position: LatLng, speedKmh: Double, state: ConvoyState): Boolean {
        val at = lastSentAt ?: return true
        val from = lastSentFrom ?: return true
        if (distanceMeters(from, position) >= FAR_METERS) return true
        return now - at >= intervalMs(state, speedKmh)
    }

    /**
     * True when nothing has gone out for [STOPPED_MS]. A parked phone gets no new GPS fixes, so
     * without this heartbeat the others would soon see it as "signal lost".
     */
    fun heartbeatDue(now: Long): Boolean = lastSentAt?.let { now - it >= STOPPED_MS } ?: false

    fun sent(now: Long, position: LatLng) {
        lastSentAt = now
        lastSentFrom = position
    }

    companion object {
        /** Moved this far since the last send: send now, whatever the interval. */
        const val FAR_METERS = 150.0
        const val URGENT_MS = 2_000L
        const val NORMAL_MS = 4_000L
        const val GATHERING_MS = 10_000L
        const val STOPPED_MS = 20_000L
        const val STOPPED_KMH = 5.0

        fun intervalMs(state: ConvoyState, speedKmh: Double): Long = when {
            state.isGathering -> GATHERING_MS
            state.status is RegroupStatus.Spread || state.signalLostIds.isNotEmpty() -> URGENT_MS
            speedKmh < STOPPED_KMH -> STOPPED_MS
            else -> NORMAL_MS
        }

        /**
         * How often the phone's GPS needs a fix (ms). The GPS is the biggest battery cost, so it
         * slows down while gathering or stopped, and stays quick on the road for turn-by-turn.
         */
        fun gpsIntervalMs(state: ConvoyState, speedKmh: Double): Long = when {
            state.isEnded -> 10_000L
            state.isGathering -> 5_000L
            speedKmh < STOPPED_KMH -> 5_000L
            else -> 2_000L
        }
    }
}
