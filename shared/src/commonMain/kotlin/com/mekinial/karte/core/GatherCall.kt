package com.mekinial.karte.core

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * The one quick call at the meeting point: whoever leads tells everyone when you leave, anyone else
 * says they're running late. It goes out like any other call, so older versions of Karte show it too.
 */
object GatherCall {
    val ICON = KarteIcon.CLOCK
    private const val LEAVING = "Leaving in 5 min"
    private const val LATE = "Running late"
    /** Shorter, for the car screens' buttons. */
    private const val LEAVING_SHORT = "In 5 min"

    /** The button's words, or null when there's nothing to say: driving, only watching, or already there and not leading. */
    fun label(state: ConvoyState): String? = when {
        !state.isGathering || state.isIdle || state.myCar == null -> null
        state.amLeader -> LEAVING
        state.myCarId in state.checkedInIds -> null
        else -> LATE
    }

    fun shortLabel(state: ConvoyState): String? = label(state)?.let { if (it == LEAVING) LEAVING_SHORT else it }

    /** What the car screen answers after the tap. */
    fun told(state: ConvoyState): String = if (state.amLeader) "Told the convoy you leave in 5 minutes" else "Told the convoy you're running late"

    fun send() {
        val now = Clock.System.now()
        text(ConvoySession.current(), now, TimeZone.currentSystemDefault())?.let(ConvoySession::sendQuickCall)
    }

    /** With the time on the clock, as the call is still in the list a few minutes later. */
    internal fun text(state: ConvoyState, now: Instant, zone: TimeZone): String? = when (label(state)) {
        LEAVING -> {
            val at = (now + 5.minutes).toLocalDateTime(zone)
            "$LEAVING, at ${StartTimes.label(at.hour * 60 + at.minute)}"
        }
        LATE -> "Running late, go without me if you need to"
        else -> null
    }
}
