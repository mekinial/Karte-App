package com.example.regroup.core

import kotlin.test.Test
import kotlin.test.assertEquals

class RemindersTest {
    private val hour = 60 * 60 * 1000L

    @Test
    fun anHourBeforeEachUpcomingMeetYouAreGoingTo() {
        MeetStore.load(0)
        val meets = MeetStore.current()
        val going = meets.first()
        val now = meets.minOf { it.startsAtEpochMs } - 5 * hour
        val reminders = Reminders.due(meets, now) { it.id == going.id }
        assertEquals(listOf(going.id), reminders.map { it.meetId })
        assertEquals(going.startsAtEpochMs - hour, reminders.single().atEpochMs)
        assertEquals("${going.title} starts in an hour", reminders.single().title)
    }

    @Test
    fun noReminderOnceAMeetHasStarted() {
        MeetStore.load(0)
        val meets = MeetStore.current()
        val after = meets.maxOf { it.startsAtEpochMs } + 1
        assertEquals(emptyList(), Reminders.due(meets, after) { true })
    }

    @Test
    fun aMeetStartingSoonIsRemindedStraightAway() {
        MeetStore.load(0)
        val meet = MeetStore.current().first()
        val now = meet.startsAtEpochMs - 10 * 60 * 1000L
        assertEquals(now, Reminders.due(listOf(meet), now) { true }.single().atEpochMs)
    }

    @Test
    fun aMeetStartingSoonIsRemindedOnlyOnce() {
        MeetStore.load(0)
        val meet = MeetStore.current().first()
        val now = meet.startsAtEpochMs - 10 * 60 * 1000L
        val first = Reminders.due(listOf(meet), now) { true }
        val sent = Reminders.sentAfter(first, emptySet(), now)
        // The list changes a minute later (someone answers): no second buzz.
        assertEquals(emptyList(), Reminders.due(listOf(meet), now + 60_000, sent) { true })
        // Moved to later: reminded again at the new time.
        val moved = meet.copy(startsAtEpochMs = meet.startsAtEpochMs + 3 * 60 * 60 * 1000L)
        assertEquals(1, Reminders.due(listOf(moved), now + 60_000, sent) { true }.size)
    }
}
