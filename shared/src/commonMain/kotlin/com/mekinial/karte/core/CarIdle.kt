package com.mekinial.karte.core

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * What a car screen shows when no convoy has been started: your next meet and its route, or just that
 * there's none. Never the practice convoy by itself: its made-up warnings have no place in a real car.
 */
object CarIdle {
    const val TITLE = "No convoy running"
    const val NO_MEET = "Open a meet on your phone and tap Start convoy."
    const val PRACTICE = "Practice"
    /** A meet still counts as your next one this long after its start: people run late. */
    private const val LATE_MS = 3 * 60 * 60_000L
    private val singapore = LatLng(1.2834, 103.8607)
    /** The last one built: it's asked for every second, and a long route takes a while to measure. */
    @Volatile private var last: Pair<Meet?, ConvoyState>? = null

    /** What the car shows for [convoy], the convoy the phone is showing. */
    fun onCar(convoy: ConvoyState): ConvoyState {
        if (ConvoySession.wasStarted) return convoy
        val now = Clock.System.now().toEpochMilliseconds()
        val meet = nextMeet(MeetStore.current(), now) { MeetStore.myRsvp(it)?.status == RsvpStatus.GOING }
        val built = last?.takeIf { it.first == meet }?.second ?: stateFor(meet).also { last = meet to it }
        return if (meet == null) built else built.copy(idleNote = note(meet, now, TimeZone.currentSystemDefault()))
    }

    /** Starts the practice convoy, when the driver asks for it on the car screen. */
    fun startPractice() {
        ConvoySession.startConvoy(MeetStore.current().firstOrNull { it.demo } ?: SampleMeets.sundayRun(Clock.System.now().toEpochMilliseconds()))
    }

    internal fun nextMeet(meets: List<Meet>, now: Long, isGoing: (Meet) -> Boolean): Meet? =
        meets.filter { !it.demo && it.startsAtEpochMs > now - LATE_MS && isGoing(it) }.minByOrNull { it.startsAtEpochMs }

    internal fun stateFor(meet: Meet?): ConvoyState =
        if (meet == null) {
            // A spot on the map and nothing on it: no route to draw.
            ConvoyState(Route(listOf(singapore, singapore)), emptyList(), 600.0, phase = ConvoyPhase.GATHERING, idleNote = NO_MEET)
        } else {
            ConvoyState(
                meet.route, emptyList(), 600.0, title = meet.title, destinationName = meet.destination.name,
                phase = ConvoyPhase.GATHERING, meetingPointName = meet.meetingPoint.name, stops = meet.stops, via = meet.via,
                idleNote = meet.title,
            )
        }

    /** "Next: Sunrise run, tomorrow 7 am. Start it on your phone." */
    internal fun note(meet: Meet, now: Long, zone: TimeZone): String {
        val at = Instant.fromEpochMilliseconds(meet.startsAtEpochMs).toLocalDateTime(zone)
        val today = Instant.fromEpochMilliseconds(now).toLocalDateTime(zone).date
        val day = when (at.date) {
            today -> "today"
            today.plus(1, DateTimeUnit.DAY) -> "tomorrow"
            else -> "${at.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }} ${at.day} ${at.month.name.take(3).lowercase().replaceFirstChar { it.uppercase() }}"
        }
        return "Next: ${meet.title}, $day ${StartTimes.label(at.hour * 60 + at.minute)}. Start it on your phone."
    }
}
