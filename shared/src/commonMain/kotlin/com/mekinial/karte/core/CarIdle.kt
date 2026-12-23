package com.mekinial.karte.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * What the car screens show: the convoy you started, and with none, your next meet and its route, or
 * just that there's none. Never the practice convoy by itself: its made-up warnings have no place in a
 * real car. Both car screens follow [state] (Swift: [watch]).
 */
object CarIdle {
    const val TITLE = "No convoy running"
    const val NO_MEET = "Open a meet on your phone and tap Start convoy."
    const val PRACTICE = "Practice"
    /** A meet still counts as your next one this long after its start: people run late. */
    private const val LATE_MS = 3 * 60 * 60_000L
    private val singapore = LatLng(1.2834, 103.8607)
    /** Start convoy is on the car screen this long before the meet. */
    private const val START_EARLY_MS = 3 * 60 * 60_000L
    const val START = "Start convoy"
    const val NAVIGATE = "Navigate"
    /** A finished convoy stays this long, then the next meet is back. */
    internal const val KEEP_MS = 60_000L
    /** How often to look again by itself: "today" becomes "tomorrow", a meet goes by. */
    private const val LOOK_AGAIN_MS = 15_000L
    /** The last one built: it's asked for often, and a long route takes a while to measure. */
    @Volatile private var last: Pair<Meet?, ConvoyState>? = null

    /** Your meets count too, not only the convoy: a meet you just said yes to shows up here at once. */
    val state: Flow<ConvoyState> =
        combine(ConvoySession.state, MeetStore.meets, flow { while (true) { emit(Unit); delay(LOOK_AGAIN_MS) } }) { convoy, _, _ -> onCar(convoy) }
            .distinctUntilChanged()

    fun current(): ConvoyState = onCar(ConvoySession.current())

    /** Watches every new state, on a background thread. For Swift. */
    fun watch(onChange: (ConvoyState) -> Unit): Watcher = Watcher(sharedScope.launch { state.collect { onChange(it) } })

    private val finished = Finished()

    /** What the car shows for [convoy], the convoy the phone is showing. */
    private fun onCar(convoy: ConvoyState): ConvoyState {
        val now = Clock.System.now().toEpochMilliseconds()
        val recent = ConvoySession.wasStarted() && !finished.isOld(convoy, ConvoySession.isPractice(), now)
        // One that couldn't start isn't "ended": your meet stays, with the reason, to try again.
        val problem = convoy.startProblem.takeIf { recent }
        if (recent && problem == null) return convoy
        // Everyone's been at the finish for a while: a practice drive nobody ended would use the GPS for ever.
        if (ConvoySession.isPractice()) ConvoySession.endConvoy()
        val meet = nextMeet(MeetStore.current(), now) { MeetStore.myRsvp(it)?.status == RsvpStatus.GOING }
        val built = last?.takeIf { it.first == meet }?.second ?: stateFor(meet).also { last = meet to it }
        if (meet == null) return built
        val canStart = canStart(meet, now)
        return built.copy(
            idleNote = problem ?: note(meet, now, TimeZone.currentSystemDefault(), canStart),
            canStart = canStart,
            messages = listOfNotNull(problem),
        )
    }

    /**
     * Whether a convoy finished long enough ago to make way for your next meet. One that was already
     * over when the car connected makes way at once.
     */
    internal class Finished {
        @Volatile private var lookedAt = 0L
        @Volatile private var overAt: Long? = null

        fun isOld(convoy: ConvoyState, practice: Boolean, now: Long): Boolean {
            val watching = now - lookedAt < KEEP_MS
            lookedAt = now
            // A live convoy ends by itself a while after everyone's there; a practice one just stands there.
            if (!convoy.isEnded && !(practice && convoy.allArrived)) {
                overAt = null
                return false
            }
            val since = overAt ?: (if (watching) now else now - KEEP_MS).also { overAt = it }
            return now - since >= KEEP_MS
        }
    }

    /**
     * Starts (or joins) your next meet's convoy from the car screen, as Start convoy on the phone does.
     * False when there's none to start by now.
     */
    fun startNextMeet(): Boolean {
        val now = Clock.System.now().toEpochMilliseconds()
        val meet = nextMeet(MeetStore.current(), now) { MeetStore.myRsvp(it)?.status == RsvpStatus.GOING } ?: return false
        if (!canStart(meet, now)) return false
        ConvoySession.startConvoy(meet)
        return true
    }

    /** Not days ahead by a stray tap, and not from a copy saved without a connection. */
    internal fun canStart(meet: Meet, now: Long): Boolean = !meet.savedCopy && meet.startsAtEpochMs - now < START_EARLY_MS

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
    internal fun note(meet: Meet, now: Long, zone: TimeZone, canStart: Boolean = false): String =
        "Next: ${meet.title}, ${whenText(meet, now, zone)}." + if (canStart) "" else " Start it on your phone."

    /** "today 7 am", "tomorrow 7 am", "Sat 9 Jan 7 am". */
    internal fun whenText(meet: Meet, now: Long, zone: TimeZone): String {
        val at = Instant.fromEpochMilliseconds(meet.startsAtEpochMs).toLocalDateTime(zone)
        val today = Instant.fromEpochMilliseconds(now).toLocalDateTime(zone).date
        val day = when (at.date) {
            today -> "today"
            today.plus(1, DateTimeUnit.DAY) -> "tomorrow"
            else -> "${at.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }} ${at.day} ${at.month.name.take(3).lowercase().replaceFirstChar { it.uppercase() }}"
        }
        return "$day ${StartTimes.label(at.hour * 60 + at.minute)}"
    }
}
