package com.mekinial.karte.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SuddenStopTest {
    /** Feeds GPS speeds 2 s apart, as the phones read them while moving; returns which ones fired. */
    private fun fires(vararg speeds: Double, detector: SuddenStopDetector = SuddenStopDetector(), start: Long = 0L): List<Boolean> =
        speeds.mapIndexed { i, kmh -> detector.update(start + i * 2_000L, kmh) }

    @Test
    fun anEmergencyStopFires() {
        // 100 km/h to a standstill in about 4 s; GPS averages blur it.
        assertEquals(listOf(false, false, false, true), fires(100.0, 70.0, 12.0, 0.0))
    }

    @Test
    fun spiritedDrivingDoesNot() {
        assertFalse(true in fires(120.0, 80.0, 50.0, 90.0, 130.0)) // braking hard for a corner
        assertFalse(true in fires(100.0, 40.0, 15.0, 30.0, 70.0)) // a hairpin
        assertFalse(true in fires(60.0, 45.0, 30.0, 15.0, 5.0, 0.0)) // an ordinary stop at lights
        assertFalse(true in fires(30.0, 0.0)) // too slow to begin with
    }

    @Test
    fun itFiresOncePerStop() {
        val d = SuddenStopDetector()
        assertEquals(listOf(false, true, false, false), fires(100.0, 0.0, 0.0, 0.0, detector = d))
        // Pulls away, then stops hard again.
        assertEquals(listOf(false, false, true), fires(40.0, 90.0, 0.0, detector = d, start = 20_000L))
    }

    private val route = Route(SampleMeets.sundayRunPath)

    private fun state(aishaAt: Double = 1800.0, stops: List<SuddenStop> = listOf(SuddenStop("a", "Aisha (leader)", 1800.0, 0L))) = ConvoyState(
        route, listOf(Car("a", "Aisha (leader)", aishaAt, 0.0), Car("me", "You", 1000.0, 0.0)), 600.0,
        myCarId = "me", suddenStops = stops, slowCarIds = setOf("a"),
    )

    @Test
    fun theCarsBehindAreWarned() {
        val ahead = state().suddenStopAhead!!
        assertEquals("⚠️ Aisha stopped suddenly, 800 m ahead", ahead.text)
        assertNull(state().slowAhead) // shown once, in red, not again in yellow
        assertNull(state(aishaAt = 500.0).suddenStopAhead) // behind you
        assertNull(state(stops = emptyList()).suddenStopAhead)
        assertNull(state().copy(myCarId = null).suddenStopAhead) // only watching
        assertEquals("⚠️ Aisha stopped suddenly, just ahead", SuddenStopAhead(state().suddenStops[0], 20.0).text)
    }

    @Test
    fun theWarningGoesWhenTheCarMovesOn() {
        val stop = SuddenStop("a", "Aisha", 1800.0, 0L)
        val stopped = listOf(Car("a", "Aisha", 1800.0, 0.0))
        val moving = listOf(Car("a", "Aisha", 1850.0, 45.0))
        assertEquals(listOf(stop), SuddenStops.prune(listOf(stop), 60_000L, stopped))
        assertTrue(SuddenStops.prune(listOf(stop), 60_000L, moving).isEmpty())
        // Its old, fast position may still be all we have when the stop arrives.
        assertEquals(listOf(stop), SuddenStops.prune(listOf(stop), 2_000L, moving))
        assertTrue(SuddenStops.prune(listOf(stop), SuddenStops.LIFETIME_MS, stopped).isEmpty())
    }

    @Test
    fun aMessageRoundTrips() {
        val text = SuddenStops.encode(1234.6)
        assertEquals("⚠️ Stopped suddenly", SuddenStops.note(text))
        assertEquals(SuddenStop("a", "Aisha", 1234.0, 5L), SuddenStops.decode("a", "Aisha", text, 5L))
        assertNull(SuddenStops.decode("a", "Aisha", "Need fuel", 5L))
        assertNull(SuddenStops.decode("", "Aisha", text, 5L))
    }

    @Test
    fun aLiveSuddenStopReachesTheCarBehind() = kotlinx.coroutines.test.runTest {
        val backend = InMemoryConvoyBackend()
        val meet = SampleMeets.sundayRun(0)
        val route = meet.route
        var now = 1_000_000L
        val a = LiveConvoy("c1", meet, backend, backgroundScope, clock = { now }, myCarId = "a", myName = "Aisha")
        val b = LiveConvoy("c1", meet, backend, backgroundScope, clock = { now }, myCarId = "b", myName = "Ben")
        a.start(); b.start()
        testScheduler.runCurrent()
        var aAt = 2000.0
        var bAt = 1000.0
        fun second(aKmh: Double) {
            aAt += aKmh / 3.6
            bAt += 25.0
            a.updateMyPosition(route.pointAt(aAt))
            b.updateMyPosition(route.pointAt(bAt))
            testScheduler.runCurrent()
            now += 1000
        }
        repeat(5) { second(100.0) }
        assertNull(b.state.value.suddenStopAhead)
        second(0.0) // Aisha stops dead
        val ahead = b.state.value.suddenStopAhead
        assertEquals("a", ahead?.stop?.carId)
        assertTrue(ahead!!.text.startsWith("⚠️ Aisha stopped suddenly"))
        assertEquals("Aisha: ⚠️ Stopped suddenly", b.state.value.messages.first())
        // A few seconds on, still stopped: still warned. Then she drives off and it goes.
        repeat(3) { second(0.0) }
        assertTrue(b.state.value.suddenStopAhead != null)
        repeat(12) { second(60.0) }
        b.refresh()
        assertNull(b.state.value.suddenStopAhead)
    }

    /** The share of stops from [kmh], braking at [decel] m/s², that are spotted with a GPS that lags 0.7 s and reads every second. */
    private fun spotted(kmh: Double, decel: Double): Double {
        val random = kotlin.random.Random(7)
        val runs = 200
        return (0 until runs).count {
            val detector = SuddenStopDetector()
            val phase = random.nextInt(20)
            var gps = kmh
            (0..400).any { i -> // 20 seconds, braking after 6
                val speed = (kmh - ((i - 120) / 20.0).coerceAtLeast(0.0) * decel * 3.6).coerceAtLeast(0.0)
                gps += (speed - gps) * 0.05 / 0.7
                i % 20 == phase && detector.update(i * 50L, (gps + random.nextDouble(-1.0, 1.0)).coerceAtLeast(0.0))
            }
        } / runs.toDouble()
    }

    @Test
    fun everyEmergencyStopIsSpottedAndNoStopAtLightsIs() {
        for (kmh in listOf(55.0, 60.0, 70.0, 90.0, 110.0)) {
            assertEquals(1.0, spotted(kmh, 7.0), "emergency stop from $kmh")
            assertEquals(0.0, spotted(kmh, 3.0), "firm braking from $kmh")
        }
        assertEquals(1_000L, SendPacer.gpsIntervalMs(state(), 60.0))
    }

    @Test
    fun theDistanceIsToWhereItStoppedNotToWhereItsOldSpeedWouldPutIt() {
        val s = state().copy(cars = listOf(Car("a", "Aisha (leader)", 1860.0, 90.0), Car("me", "You", 1000.0, 0.0)))
        assertEquals(state().suddenStopAhead!!.metersAhead, s.suddenStopAhead!!.metersAhead)
    }
}
