package com.mekinial.karte.core

/**
 * A pop-up on the car's screen: a short [title] (a small CarPlay screen fits two lines of about ten
 * letters), and one line under it. [urgent] ones replace whatever
 * is showing. [key] stays the same for the same warning.
 */
data class CarAlert(val key: String, val title: String, val text: String, val urgent: Boolean) {
    val seconds: Int get() = if (urgent) 12 else 8
}

/**
 * Which warning Android Auto or CarPlay pops up, and when: the same ones as on the phone, each once,
 * one at a time. The others wait their turn, and are dropped if they're over by then. Only a car that
 * stopped suddenly doesn't wait.
 */
class CarAlerts {
    private val announcer = NoteAnnouncer()
    private val waiting = mutableSetOf<String>()
    private var busyUntil = Long.MIN_VALUE

    /** The pop-up to show now, or null. Call it on every update; [now] is this phone's clock. */
    fun next(state: ConvoyState, now: Long): CarAlert? {
        val notes = notes(state)
        announcer.fresh(notes, now).mapTo(waiting) { it.key }
        waiting.retainAll(notes.mapTo(HashSet()) { it.key })
        val note = notes.firstOrNull { it.key in waiting } ?: return null // most urgent first
        if (now < busyUntil && !note.urgent) return null
        waiting -= note.key
        val alert = CarAlert(note.key, title(note, state), note.text, note.urgent)
        busyUntil = now + alert.seconds * 1000L
        return alert
    }

    private fun notes(state: ConvoyState): List<DriveNote> {
        val notes = state.driveNotes.filter { it.kind != DriveNoteKind.OFFLINE } // nothing to do about it while driving
        // A split you can't do anything about: the car says who fell behind, as its map is easy to miss.
        val othersSplit = !state.isEnded && !state.isTogether && notes.none { it.kind == DriveNoteKind.SPLIT }
        return if (othersSplit) notes + DriveNote(DriveNoteKind.SPLIT, state.statusDetail, "split-others", null) else notes
    }

    private fun title(note: DriveNote, state: ConvoyState): String = when (note.kind) {
        DriveNoteKind.SUDDEN_STOP -> "Sudden stop"
        DriveNoteKind.SLOW_CAR -> "Slow car ahead"
        DriveNoteKind.CALL -> "From the convoy"
        DriveNoteKind.SPLIT -> state.statusTitle
        DriveNoteKind.REPORT -> state.reportAhead?.let { "${it.report.kind.label} ahead" } ?: "Reported ahead"
        DriveNoteKind.CAMERA -> "Speed camera"
        DriveNoteKind.OFFLINE -> state.statusTitle
    }
}
