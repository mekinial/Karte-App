package com.mekinial.karte.core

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

    @Test
    fun theSharingNotificationSaysHowTheConvoyIsDoing() {
        val driving = CarIdle.stateFor(SampleMeets.sundayRun(0)).copy(
            idleNote = null, phase = ConvoyPhase.DRIVING, myCarId = "me",
            cars = listOf(Car("a", "Aisha", 5000.0, 70.0), Car("me", "You", 4800.0, 70.0), Car("d", "Dev", 4600.0, 70.0)),
        )
        assertEquals("Together · 2nd of 3", LocationNotice.convoyNow(driving))
        assertEquals("2nd", LocationNotice.chip(driving, ""))
        assertEquals("350 m", LocationNotice.chip(driving, "350 m"))
        val apart = driving.copy(cars = driving.cars.map { if (it.id == "d") it.copy(metersAlongRoute = 2000.0) else it })
        assertEquals("1 car cut off", LocationNotice.convoyNow(apart))
        assertEquals("Split", LocationNotice.chip(apart, ""))
        assertEquals("No signal", LocationNotice.convoyNow(apart.copy(connectionLost = true)))
        assertEquals("Gathering · 1 of 3 here", LocationNotice.convoyNow(driving.copy(phase = ConvoyPhase.GATHERING, checkedInIds = setOf("a"))))
        val text = LocationNotice.text(LocationUse.SHARING, "Sunday run", "", "Leave convoy", "Convoy together")
        assertEquals(LocationNotice.Text("Convoy together", "Sharing your location · Sunday run", "Leave convoy"), text)
        val turning = LocationNotice.text(LocationUse.SHARING, "Sunday run", "", "Leave convoy", "1 car cut off", "350 m · Turn right onto Raffles Avenue")
        assertEquals(LocationNotice.Text("350 m · Turn right onto Raffles Avenue", "1 car cut off · Sharing your location", "Leave convoy"), turning)
    }
}
