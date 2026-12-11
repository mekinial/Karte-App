package com.example.regroup.core

/** A notification the phone shows by itself before a meet you're going to. */
data class Reminder(val meetId: String, val atEpochMs: Long, val title: String, val text: String)

object Reminders {
    const val LEAD_MS = 60 * 60 * 1000L

    /**
     * The reminders that should be set now: one an hour before each meet you're going to that
     * hasn't started. Each phone sets these from this list and cancels any it set before that
     * aren't in it (a changed answer, a cancelled or moved meet).
     */
    fun due(meets: List<Meet>, nowEpochMs: Long, isGoing: (Meet) -> Boolean): List<Reminder> =
        meets.filter { it.startsAtEpochMs > nowEpochMs && isGoing(it) }.map { meet ->
            val at = (meet.startsAtEpochMs - LEAD_MS).coerceAtLeast(nowEpochMs)
            Reminder(
                meetId = meet.id,
                atEpochMs = at,
                title = if (meet.startsAtEpochMs - nowEpochMs > LEAD_MS) "${meet.title} starts in an hour" else "${meet.title} starts soon",
                text = "Meet at ${meet.meetingPoint.name}. Open Regroup to start the convoy when you arrive.",
            )
        }

    /** The reminders for the meets in [MeetStore] you're going to. */
    fun dueNow(nowEpochMs: Long): List<Reminder> =
        due(MeetStore.current(), nowEpochMs) { MeetStore.myRsvp(it)?.status == RsvpStatus.GOING }
}
