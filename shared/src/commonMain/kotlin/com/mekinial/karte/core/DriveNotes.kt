package com.mekinial.karte.core

import com.russhwolf.settings.Settings
import kotlin.math.roundToInt

/**
 * Something another driver told the convoy ("Need fuel"), shown over the map for a moment and spoken,
 * so nobody has to look through a list while driving. [atEpochMs] is when this phone heard it, by its
 * own clock. An empty [from] is Karte itself ("Setting off without Dev").
 */
data class ConvoyCall(val carId: String, val from: String, val text: String, val atEpochMs: Long) {
    val line: String get() = if (from.isEmpty()) text else "$from: $text"
    val icon: KarteIcon? get() = iconFor(text)
    internal val asksForFuel: Boolean get() = "need fuel" in text.lowercase()

    companion object {
        /** How long a call stays over the map. */
        const val SHOW_MS = 20_000L
        /** The most kept at once; a newer one pushes the oldest out. */
        const val MAX = 3

        fun add(calls: List<ConvoyCall>, call: ConvoyCall): List<ConvoyCall> = (calls + call).takeLast(MAX)

        fun prune(calls: List<ConvoyCall>, now: Long): List<ConvoyCall> = calls.filter { now - it.atEpochMs in 0 until SHOW_MS }

        private fun iconFor(text: String): KarteIcon? {
            val t = text.lowercase()
            return when {
                "fuel" in t -> KarteIcon.FUEL
                "need a stop" in t || "need a break" in t -> KarteIcon.REST
                "pulled over" in t -> KarteIcon.PULLED_OVER
                "leaving in" in t || "running late" in t -> KarteIcon.CLOCK
                else -> null
            }
        }
    }
}

/** "Setting off without Dev and Mo", or null when nobody is missing. */
internal fun settingOffWithout(missing: List<String>): String? {
    val names = missing.map(DriveNotes::shortName)
    return when (names.size) {
        0 -> null
        1 -> "Setting off without ${names[0]}"
        2 -> "Setting off without ${names[0]} and ${names[1]}"
        else -> "Setting off without ${names[0]} and ${names.size - 1} others"
    }
}

enum class DriveNoteKind { SUDDEN_STOP, SLOW_CAR, CALL, SPLIT, REPORT, CAMERA, OFFLINE }

/**
 * One thing to tell the driver. [key] stays the same while it's the same thing (its distance counts
 * down), so the phones buzz and speak once. [spoken] is how it's said aloud, or null when it isn't.
 */
data class DriveNote(val kind: DriveNoteKind, val text: String, val key: String, val spoken: String?, val icon: KarteIcon? = null) {
    /** A car stopped suddenly ahead: drawn in red, with a stronger buzz, and spoken before anything else. */
    val urgent: Boolean get() = kind == DriveNoteKind.SUDDEN_STOP
}

/** What to tell the driver, most urgent first: worked out here so both phones and the car screens agree. */
internal object DriveNotes {
    /** A report further than this waits behind "catch up" or "slow down"; closer, it comes first. */
    const val NEAR_METERS = 1000.0

    fun of(s: ConvoyState): List<DriveNote> = buildList {
        s.suddenStopAhead?.let {
            val name = shortName(it.stop.from)
            add(DriveNote(DriveNoteKind.SUDDEN_STOP, it.text, "stop-${it.stop.carId}-${it.stop.atEpochMs}", "Careful. $name stopped suddenly, ${spokenAhead(it.metersAhead)}.", KarteIcon.HAZARD))
        }
        s.slowAhead?.let {
            add(DriveNote(DriveNoteKind.SLOW_CAR, it.text, "slow-${it.car.id}", spokenSlow(it), KarteIcon.SLOW))
        }
        if (!s.isEnded) {
            s.calls.asReversed().forEach { // the newest first
                // Someone low on fuel: where the convoy can next stop for it.
                val station = if (it.asksForFuel) s.fuelFor(it.carId) else null
                val said = if (it.from.isEmpty()) "${it.text}." else "${shortName(it.from)}: ${it.text}."
                add(DriveNote(
                    DriveNoteKind.CALL, it.line + station?.let { f -> " · ${f.stop.name} in ${roughDistance(f.metersAhead)}" }.orEmpty(),
                    "call-${it.carId}-${it.atEpochMs}", said + station?.let { f -> " ${f.stop.name}, ${spokenAhead(f.metersAhead)}." }.orEmpty(), it.icon,
                ))
            }
        }
        val split = s.myPrompt?.let { DriveNote(DriveNoteKind.SPLIT, it, splitKey(s), spokenSplit(s)) }
        val road = listOfNotNull(
            s.reportAhead?.let {
                it.metersAhead to DriveNote(
                    DriveNoteKind.REPORT, it.text, "report-${it.report.kind.name}-${it.report.metersAlongRoute.toLong()}",
                    "${it.report.kind.label} ${spokenAhead(it.metersAhead)}, reported by ${shortName(it.report.from)}.", it.report.kind.icon,
                )
            },
            s.cameraAhead?.let {
                it.metersAhead to DriveNote(DriveNoteKind.CAMERA, it.text, "camera-${it.camera.metersAlongRoute.toLong()}", "Speed camera ${spokenAhead(it.metersAhead)}.", KarteIcon.CAMERA)
            },
        ).sortedBy { it.first }
        road.filter { it.first <= NEAR_METERS }.forEach { add(it.second) }
        split?.let(::add)
        road.filter { it.first > NEAR_METERS }.forEach { add(it.second) }
        s.connectionNote?.let { add(DriveNote(DriveNoteKind.OFFLINE, it, "offline", null)) }
    }

    /** Falling behind yourself is news even while the leader or the others are already being told about a split. */
    private fun splitKey(s: ConvoyState): String =
        if ((s.status as? GapStatus.Spread)?.cutOff.orEmpty().any { it.id == s.myCarId }) "split-me" else "split-lead"

    fun shortName(name: String): String = name.removeSuffix(" (leader)")

    private fun spokenSlow(slow: SlowAhead): String {
        val stopped = slow.car.speedKmh < SlowTraffic.STOPPED_KMH
        val name = shortName(slow.car.driver)
        val what = when {
            slow.others == 0 -> if (stopped) "$name has stopped" else "$name is going slowly"
            else -> "$name and ${slow.others} ${if (slow.others == 1) "other" else "others"} ${if (stopped) "have stopped" else "are going slowly"}"
        }
        return "$what, ${spokenAhead(slow.metersAhead)}."
    }

    private fun spokenSplit(s: ConvoyState): String? {
        val split = s.status as? GapStatus.Spread ?: return null
        if (split.cutOff.any { it.id == s.myCarId }) {
            val mine = s.myCar ?: return null
            val ahead = split.firstBreak.ahead
            return "You're ${spokenDistance(ahead.metersAlongRoute - mine.metersAlongRoute)} behind ${shortName(ahead.driver)}. Catch up safely."
        }
        val behind = split.widest.behind
        val who = if (split.cutOff.size == 1) "${shortName(behind.driver)} has fallen behind" else "${split.cutOff.size} cars have fallen behind"
        return "$who. Slow down when it's safe."
    }

    private fun spokenAhead(meters: Double) = if (meters < 50) "just ahead" else "${spokenDistance(meters)} ahead"

    /** "800 metres", "1.2 kilometres": written out, as the phones' voices read "m" and "km" differently. */
    fun spokenDistance(meters: Double): String {
        if (meters < 975) return "${((meters / 50).roundToInt() * 50).coerceAtLeast(50)} metres"
        val tenths = (meters / 100).roundToInt()
        if (tenths == 10) return "1 kilometre"
        return if (tenths % 10 == 0) "${tenths / 10} kilometres" else "${tenths / 10}.${tenths % 10} kilometres"
    }
}

/**
 * Picks out the notes that are new, so each is announced once: by the voice on the phones, and as a
 * pop-up on the car screens. A note that goes and soon comes back (a gap right at the limit, a car
 * creeping in a queue) isn't announced again at once: only if it's there again, or still, once it has
 * been quiet for a while.
 */
class NoteAnnouncer {
    /** The announced notes still showing, and when each one that went away did. */
    private var announced = emptySet<String>()
    private val goneAt = HashMap<String, Long>()

    /** The notes in [state] not announced yet, most urgent first. [now] is this phone's clock. */
    fun fresh(state: ConvoyState, now: Long): List<DriveNote> = fresh(state.driveNotes, now)

    internal fun fresh(notes: List<DriveNote>, now: Long): List<DriveNote> {
        val present = notes.mapTo(HashSet()) { it.key }
        (announced - present).forEach { goneAt[it] = now }
        // One held back stays out of [announced], so it's asked about again next time.
        val new = notes.filter { n -> n.key !in announced && goneAt[n.key]?.let { now - it > quietMs(n.kind) } ?: true }
        announced = announced.filterTo(HashSet()) { it in present } + new.map { it.key }
        // Long gone: forgotten, so a day of driving doesn't pile up.
        goneAt.entries.removeAll { now - it.value > FORGET_MS }
        return new
    }

    private fun quietMs(kind: DriveNoteKind) = if (kind == DriveNoteKind.SPLIT) SPLIT_QUIET_MS else QUIET_MS

    companion object {
        /** A split that closes and opens again within this long isn't announced again. */
        const val SPLIT_QUIET_MS = 60_000L
        const val QUIET_MS = 3 * 60_000L
        private const val FORGET_MS = 60 * 60_000L
    }
}

/**
 * Whether warnings are spoken ("Aisha stopped suddenly, 800 metres ahead"), kept on this phone. On
 * unless the driver switches it off: hearing a warning takes no look at the screen.
 */
object SpokenWarnings {
    private const val KEY = "karte-spoken-warnings"
    private val settings: Settings by lazy { Settings() }

    // No stored settings (unit tests on a plain JVM): on, as on a new phone.
    fun isOn(): Boolean = runCatching { settings.getBoolean(KEY, true) }.getOrDefault(true)

    fun set(on: Boolean) {
        runCatching { settings.putBoolean(KEY, on) }
    }
}

/** The line under "12.3 km to Woodlands", the same on both phones: only what a driver needs to know. */
object WhereYouStand {
    /**
     * [denied]: Karte may not use the location. [waiting]: no GPS position yet. [live]: a real convoy,
     * not a practice one. Null when there's nothing to say: your real position is on the map.
     */
    fun note(state: ConvoyState, denied: Boolean, waiting: Boolean, live: Boolean): String? = when {
        state.isEnded -> "Convoy ended."
        state.myCarId == null || state.myCar == null -> "You're watching this convoy. To drive along, open the meet and tap Going."
        state.isGathering -> when {
            state.myCarId in state.checkedInIds -> "You're checked in at ${state.meetingPointName}."
            denied && live -> "Location is off, so you can't be checked in. Anyone can tap Set off now when you're all here."
            denied -> "Location is off, so you'll be checked in automatically in the practice convoy."
            else -> "You'll be checked in when you reach ${state.meetingPointName}."
        }
        state.myPositionFromGps -> null
        live && denied -> "Location is off, so the others can't see where you are."
        live && waiting -> "Waiting for GPS…"
        live -> "You're too far from the route for the others to see you."
        denied -> "Practice drive: location is off, so your car drives itself."
        waiting -> "Practice drive: waiting for GPS, so your car drives itself."
        else -> "Practice drive: your car drives itself."
    }
}
