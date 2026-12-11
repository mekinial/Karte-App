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
}
