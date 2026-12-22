package com.mekinial.karte.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CarAlertsTest {
    private val route = Route(listOf(LatLng(1.30, 103.60), LatLng(1.30, 103.90))) // about 33 km
    private fun car(id: String, meters: Double, name: String = id) = Car(id, name, meters, 70.0)
    private fun convoy(vararg cars: Car, me: String? = "me") =
        ConvoyState(route, cars.toList(), 600.0, myCarId = me, leaderCarId = cars.first().id)

    private val together = convoy(car("a", 7300.0, "Aisha (leader)"), car("me", 7000.0))
    private val camera = SpeedCamera(route.pointAt(7500.0), 7500.0, 90)
    private val call = ConvoyCall("d", "Dev", "Need fuel", 9)
    private val stop = SuddenStop("a", "Aisha (leader)", 7300.0, 5)

    @Test
    fun oneAtATimeAndEachOnce() {
        val alerts = CarAlerts()
        val s = together.copy(cameras = listOf(camera), calls = listOf(call))
        assertEquals("From the convoy", alerts.next(s, 0)?.title)
        assertNull(alerts.next(s, 5_000)) // the camera waits
        assertEquals("Speed camera ahead", alerts.next(s, 8_000)?.title)
        assertNull(alerts.next(s, 60_000))
    }

    @Test
    fun aSuddenStopDoesNotWait() {
        val alerts = CarAlerts()
        assertFalse(assertNotNull(alerts.next(together.copy(calls = listOf(call)), 0)).urgent)
        val alert = assertNotNull(alerts.next(together.copy(calls = listOf(call), suddenStops = listOf(stop)), 2_000))
        assertTrue(alert.urgent)
        assertEquals("Car stopped suddenly", alert.title)
    }

    @Test
    fun whatIsOverBeforeItsTurnIsDropped() {
        val alerts = CarAlerts()
        alerts.next(together.copy(suddenStops = listOf(stop), calls = listOf(call)), 0)
        assertNull(alerts.next(together.copy(suddenStops = listOf(stop)), 20_000))
    }

    @Test
    fun aSplitIsToldToEveryCarOnce() {
        // In the middle: nothing you can do, but you hear who fell behind.
        val split = convoy(car("a", 9000.0, "Aisha (leader)"), car("me", 8800.0), car("d", 7000.0, "Dev"))
        val alerts = CarAlerts()
        val alert = assertNotNull(alerts.next(split, 0))
        assertEquals("1 car cut off", alert.title)
        assertEquals(split.statusDetail, alert.text)
        assertNull(alerts.next(split, 30_000))
        // The leader is told what to do.
        assertEquals(split.copy(myCarId = "a").myPrompt, CarAlerts().next(split.copy(myCarId = "a"), 0)?.text)
    }

    @Test
    fun noPopUpsForLostSignalOrOnceEnded() {
        val split = convoy(car("a", 9000.0), car("me", 7000.0))
        assertNull(CarAlerts().next(split.copy(phase = ConvoyPhase.ENDED), 0))
        assertNull(CarAlerts().next(together, 0))
    }

    @Test
    fun yourOwnSplitPopsUpEvenWhileAnotherCarsIsShowing() {
        val alerts = CarAlerts()
        val others = convoy(car("a", 9000.0, "Aisha (leader)"), car("me", 8800.0), car("d", 7000.0, "Dev"))
        assertNotNull(alerts.next(others, 0))
        val mine = convoy(car("a", 9000.0, "Aisha (leader)"), car("me", 7200.0), car("d", 5000.0, "Dev"))
        assertEquals(mine.myPrompt, alerts.next(mine, 60_000)?.text)
    }
}
