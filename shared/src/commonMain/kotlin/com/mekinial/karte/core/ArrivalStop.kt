package com.mekinial.karte.core

/**
 * Stops sharing your location by itself once the drive is plainly over, so a phone left in a
 * pocket at the finish doesn't keep sharing (and using battery) until someone remembers to tap End.
 *
 * - Anyone but the organiser stops [DRIVER_AFTER_MS] after reaching the finish.
 * - The organiser, whose End ends the convoy for everyone, waits until every car has arrived and
 *   then stops [LEADER_AFTER_MS] later, so nobody still on the road loses the convoy.
 *
 * Feed it the convoy every few seconds; [due] turns true once it's time.
 */
class ArrivalStop {
    private var myArrivedAt: Long? = null
    private var allArrivedAt: Long? = null

    fun due(state: ConvoyState, now: Long): Boolean {
        if (state.isEnded || state.isGathering) return false
        val me = state.myCar ?: return false
        val arrived = state.arrived.any { it.id == me.id }
        myArrivedAt = if (arrived) myArrivedAt ?: now else null
        allArrivedAt = if (state.allArrived) allArrivedAt ?: now else null
        return if (state.amLeader) {
            allArrivedAt?.let { now - it >= LEADER_AFTER_MS } ?: false
        } else {
            myArrivedAt?.let { now - it >= DRIVER_AFTER_MS } ?: false
        }
    }

    companion object {
        const val DRIVER_AFTER_MS = 15 * 60_000L
        const val LEADER_AFTER_MS = 10 * 60_000L
    }
}
