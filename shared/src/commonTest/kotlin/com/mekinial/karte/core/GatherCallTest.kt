package com.mekinial.karte.core

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class GatherCallTest {
    private val now = Instant.fromEpochMilliseconds(1_800_000_000_000L) // 08:00 UTC
    private val waiting = CarIdle.stateFor(SampleMeets.sundayRun(0)).copy(
        idleNote = null, leaderCarId = "a", myCarId = "a",
        cars = listOf(Car("a", "Aisha", 0.0, 0.0), Car("d", "Dev", 0.0, 0.0)),
    )
    private fun text(state: ConvoyState) = GatherCall.text(state, now, TimeZone.UTC)

    @Test
    fun theLeaderSaysWhenYouLeave() {
        assertEquals("Leaving in 5 min", GatherCall.label(waiting))
        assertEquals("In 5 min", GatherCall.shortLabel(waiting))
        assertEquals("Leaving in 5 min, at 8:05 am", text(waiting))
        // Still there for the leader once checked in.
        assertEquals("Leaving in 5 min", GatherCall.label(waiting.copy(checkedInIds = setOf("a"))))
    }

    @Test
    fun theOthersSayTheyAreLateUntilTheyAreThere() {
        val dev = waiting.copy(myCarId = "d")
        assertEquals("Running late", GatherCall.label(dev))
        assertEquals("Running late, go without me if you need to", text(dev))
        assertNull(GatherCall.label(dev.copy(checkedInIds = setOf("d"))))
    }

    @Test
    fun nothingToSayWhenDrivingOrWatching() {
        assertNull(GatherCall.label(waiting.copy(phase = ConvoyPhase.DRIVING)))
        assertNull(GatherCall.label(waiting.copy(phase = ConvoyPhase.ENDED)))
        assertNull(GatherCall.label(waiting.copy(myCarId = null)))
        assertNull(GatherCall.label(CarIdle.stateFor(null)))
        assertNull(text(waiting.copy(myCarId = null)))
    }

    @Test
    fun itShowsAndIsSpokenOnTheOtherPhones() {
        val heard = waiting.copy(myCarId = "d", calls = listOf(ConvoyCall("a", "Aisha", text(waiting)!!, 0)))
        val note = heard.driveNotes.first { it.kind == DriveNoteKind.CALL }
        assertEquals("⏱️ Aisha: Leaving in 5 min, at 8:05 am", note.text)
        assertEquals("Aisha: Leaving in 5 min, at 8:05 am.", note.spoken)
    }
}
