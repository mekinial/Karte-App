package com.example.regroup.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
    fun directionsNeedTheLocationOnlyWhileRunning() {
        assertTrue(LocationNotice.directionsNeedLocation(active = true, arrived = false, problem = null)) // loading or driving
        assertFalse(LocationNotice.directionsNeedLocation(active = true, arrived = true, problem = null))
        assertFalse(LocationNotice.directionsNeedLocation(active = true, arrived = false, problem = "No road route found."))
        assertFalse(LocationNotice.directionsNeedLocation(active = false, arrived = false, problem = null))
        assertEquals(120_000L, LocationNotice.ARRIVED_STOP_MS)
    }

    @Test
    fun onlySharingSendsAFixToTheConvoy() {
        assertTrue(LocationNotice.sendsToConvoy(LocationUse.SHARING))
        assertFalse(LocationNotice.sendsToConvoy(LocationUse.DIRECTIONS))
        assertFalse(LocationNotice.sendsToConvoy(null))
        // A watcher with directions on gets the directions reason, so nothing is sent.
        assertFalse(LocationNotice.sendsToConvoy(LocationNotice.use(sharing = false, directions = true)))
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
            LocationNotice.Text("Sharing your location", "With Sunday run until you end or leave the convoy", "End convoy"),
            LocationNotice.text(LocationUse.SHARING, "Sunday run", "Woodlands waterfront"),
        )
        val directions = LocationNotice.text(LocationUse.DIRECTIONS, "Sunday run", "Woodlands waterfront")
        assertEquals("Directions to Woodlands waterfront", directions.title)
        assertEquals("Your location stays on this phone", directions.text)
        assertEquals("Stop directions", directions.action)
        assertEquals("Directions", LocationNotice.text(LocationUse.DIRECTIONS, "Sunday run", " ").title)
    }
}
