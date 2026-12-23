package com.mekinial.karte.core

import kotlinx.datetime.TimeZone

/** How the convoy is doing, for a colour: blue waiting, green together, red split, grey for none. The words always say it too. */
enum class ConvoyTone { QUIET, WAITING, TOGETHER, SPLIT }

/**
 * What the lock screen shows: how the convoy is doing, or your next meet. Anyone can read a locked
 * phone, so it never names the other drivers or says where they are.
 */
data class Glance(
    val title: String,
    val line: String,
    val tone: ConvoyTone,
    /** When your next meet starts; null while a convoy is running, or with no meet coming up. */
    val startsAtEpochMs: Long? = null,
    val meetId: String? = null,
) {
    companion object {
        const val NO_MEET = "No meets coming up"
        private const val LATE_MS = 60 * 60_000L

        fun ofConvoy(state: ConvoyState): Glance = Glance(state.lockLine, state.title, state.tone)

        /** The meets you're going to that haven't gone by, soonest first. Practice meets don't count. */
        fun nextMeets(meets: List<Meet>, now: Long): List<Meet> = nextMeets(meets, now) { MeetStore.myRsvp(it)?.status == RsvpStatus.GOING }

        internal fun nextMeets(meets: List<Meet>, now: Long, isGoing: (Meet) -> Boolean): List<Meet> =
            meets.filter { !it.demo && it.startsAtEpochMs > now - LATE_MS && isGoing(it) }.sortedBy { it.startsAtEpochMs }

        fun ofMeet(meet: Meet?, now: Long, zone: TimeZone): Glance =
            if (meet == null) {
                Glance(NO_MEET, "Open Karte to plan one", ConvoyTone.QUIET)
            } else {
                Glance(meet.title, "${CarIdle.whenText(meet, now, zone).replaceFirstChar { it.uppercase() }} · ${meet.meetingPoint.name}", ConvoyTone.WAITING, meet.startsAtEpochMs, meet.id)
            }

        fun now(now: Long): Glance =
            if (ConvoySession.isAnyRunning()) ofConvoy(ConvoySession.current())
            else ofMeet(nextMeets(MeetStore.current(), now).firstOrNull(), now, TimeZone.currentSystemDefault())
    }
}
