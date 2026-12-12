package com.example.regroup.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LocationNoticeTest {
    private val route = Route(SampleMeets.sundayRunPath)

    @Test
    fun sharingWinsAndNothingOnMeansNoService() {
        assertEquals(LocationUse.SHARING, LocationNotice.use(sharing = true, directions = true))
        assertEquals(LocationUse.SHARING, LocationNotice.use(sharing = true, directions = false))
        // A watcher with directions on: the service runs, but nothing goes to the convoy.
        assertEquals(LocationUse.DIRECTIONS, LocationNotice.use(sharing = false, directions = true))
        assertNull(LocationNotice.use(sharing = false, directions = false))
    }

    @Test
    fun directionsLeadToTheMeetingPointWhileGatheringThenTheFinish() {
        val driving = ConvoyState(route, emptyList(), 600.0, destinationName = "Woodlands waterfront", meetingPointName = "Marina Bay")
        assertEquals("Woodlands waterfront", LocationNotice.directionsTarget(driving))
        assertEquals("Marina Bay", LocationNotice.directionsTarget(driving.copy(phase = ConvoyPhase.GATHERING)))
    }

    @Test
    fun theNotificationSaysWhatTheLocationIsFor() {
        assertEquals(
            LocationNotice.Text("Sharing your location", "With Sunday run until you end the convoy", "End convoy"),
            LocationNotice.text(LocationUse.SHARING, "Sunday run", "Woodlands waterfront"),
        )
        val directions = LocationNotice.text(LocationUse.DIRECTIONS, "Sunday run", "Woodlands waterfront")
        assertEquals("Directions to Woodlands waterfront", directions.title)
        assertEquals("Your location stays on this phone", directions.text)
        assertEquals("Stop directions", directions.action)
        assertEquals("Directions", LocationNotice.text(LocationUse.DIRECTIONS, "Sunday run", " ").title)
    }
}
