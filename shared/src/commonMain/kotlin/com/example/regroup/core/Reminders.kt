package com.example.regroup.core

/**
 * A notification the phone shows by itself before a meet you're going to. [key] names this meet at
 * this time, so a moved meet is reminded again. [immediate] reminders (the meet is less than an hour
 * away) go out straight away, once: the phone remembers their keys and passes them back as alreadySent.
 */
data class Reminder(
    val meetId: String,
    val atEpochMs: Long,
    val title: String,
    val text: String,
    val key: String = meetId,
    val immediate: Boolean = false,
)

object Reminders {
    const val LEAD_MS = 60 * 60 * 1000L

    /**
     * The reminders that should be set now: one an hour before each meet you're going to that
     * hasn't started. Each phone sets these from this list and cancels any it set before that
     * aren't in it (a changed answer, a cancelled or moved meet). A meet less than an hour away is
     * reminded straight away, unless its key is in [alreadySent].
     */
    fun due(
        meets: List<Meet>,
        nowEpochMs: Long,
        alreadySent: Set<String> = emptySet(),
        isGoing: (Meet) -> Boolean,
    ): List<Reminder> =
        meets.filter { it.startsAtEpochMs > nowEpochMs && isGoing(it) }.mapNotNull { meet ->
            val key = "${meet.id}@${meet.startsAtEpochMs}"
            val immediate = meet.startsAtEpochMs - LEAD_MS <= nowEpochMs
            if (immediate && key in alreadySent) return@mapNotNull null
            Reminder(
                meetId = meet.id,
                atEpochMs = (meet.startsAtEpochMs - LEAD_MS).coerceAtLeast(nowEpochMs),
                title = if (immediate) "${meet.title} starts soon" else "${meet.title} starts in an hour",
                text = "Meet at ${meet.meetingPoint.name}. Open Karte to start the convoy when you arrive.",
                key = key,
                immediate = immediate,
            )
        }

    /** The reminders for the meets in [MeetStore] you're going to. */
    fun dueNow(nowEpochMs: Long, alreadySent: Set<String> = emptySet()): List<Reminder> =
        due(MeetStore.current(), nowEpochMs, alreadySent) { MeetStore.myRsvp(it)?.status == RsvpStatus.GOING }

    /**
     * What a phone should remember after setting [due]: the keys of reminders sent straight away,
     * plus those it remembered before for meets that haven't started yet.
     */
    fun sentAfter(due: List<Reminder>, alreadySent: Set<String>, nowEpochMs: Long): Set<String> =
        alreadySent.filter { (it.substringAfterLast('@').toLongOrNull() ?: 0L) > nowEpochMs }.toSet() +
            due.filter { it.immediate }.map { it.key }
}
