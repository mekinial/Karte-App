package com.example.regroup.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SlowTrafficTest {
    private val route = Route(SampleMeets.sundayRunPath)

    private fun state(
        mySpeed: Double = 70.0,
        slow: Set<String> = setOf("a"),
        aisha: Car = Car("a", "Aisha (leader)", 2200.0, 8.0),
        phase: ConvoyPhase = ConvoyPhase.DRIVING,
        myCarId: String? = "me",
        extra: List<Car> = emptyList(),
    ) = ConvoyState(
        route, listOf(aisha, Car("me", "You", 1000.0, mySpeed)) + extra, 600.0,
        myCarId = myCarId, slowCarIds = slow, phase = phase,
    )

    @Test
    fun aCarSlowForAWhileWarnsTheCarsBehind() {
        val ahead = state().slowAhead!!
        assertEquals("a", ahead.car.id)
        assertEquals("🐢 Aisha is down to 8 km/h, 1.2 km ahead", ahead.text)
    }

    @Test
    fun aStoppedCarSaysStopped() {
        val ahead = state(aisha = Car("a", "Aisha", 1420.0, 0.0)).slowAhead!!
        assertEquals("🐢 Aisha has stopped, 400 m ahead", ahead.text)
    }

    @Test
    fun severalSlowCarsAreCounted() {
        val ben = Car("b", "Ben", 2300.0, 2.0)
        val ahead = state(slow = setOf("a", "b"), aisha = Car("a", "Aisha", 2200.0, 3.0), extra = listOf(ben)).slowAhead!!
        assertEquals("Aisha", ahead.car.driver) // the nearest
        assertEquals("🐢 Aisha and 1 other have stopped, 1.2 km ahead", ahead.text)
    }

    @Test
    fun noWarningWhenItDoesNotHelp() {
        assertNull(state(slow = emptySet()).slowAhead) // not slow for long enough yet
        assertNull(state(mySpeed = 10.0).slowAhead) // you're in it already
        assertNull(state(aisha = Car("a", "Aisha", 1100.0, 0.0)).slowAhead) // right in front: you can see it
        assertNull(state(aisha = Car("a", "Aisha", 5000.0, 0.0)).slowAhead) // 4 km at 70 km/h: may clear before you get there
        assertNull(state(aisha = Car("a", "Aisha", 500.0, 0.0)).slowAhead) // behind you
        assertNull(state(myCarId = null).slowAhead) // only watching
        assertNull(state(phase = ConvoyPhase.GATHERING).slowAhead)
        assertNull(state().copy(signalLostIds = setOf("a")).slowAhead) // its speed is old news
    }

    @Test
    fun aShortStopInTownIsNotSlowTraffic() {
        var w = SlowTraffic.track(SlowTraffic.Watch(), "a", 50.0, 0L)
        w = SlowTraffic.track(w, "a", 0.0, 4_000L)
        w = SlowTraffic.track(w, "a", 3.0, 30_000L) // still slow: keeps the first time
        assertTrue(SlowTraffic.slowIds(w, 30_000L).isEmpty())
        assertEquals(setOf("a"), SlowTraffic.slowIds(w, 4_000L + SlowTraffic.SLOW_FOR_MS))
        w = SlowTraffic.track(w, "a", 60.0, 50_000L) // moving again
        assertTrue(w.slowSince.isEmpty())
    }

    @Test
    fun brakingHardFromSpeedCountsSoon() {
        var w = SlowTraffic.track(SlowTraffic.Watch(), "a", 130.0, 0L)
        w = SlowTraffic.track(w, "a", 10.0, 8_000L)
        assertTrue(SlowTraffic.slowIds(w, 12_000L).isEmpty())
        assertEquals(setOf("a"), SlowTraffic.slowIds(w, 8_000L + SlowTraffic.SUDDEN_CONFIRM_MS))
        // Fast a long while ago doesn't count: that's a stop in town.
        var t = SlowTraffic.track(SlowTraffic.Watch(), "b", 130.0, 0L)
        t = SlowTraffic.track(t, "b", 10.0, SlowTraffic.SUDDEN_MS + 5_000L)
        assertTrue(SlowTraffic.slowIds(t, SlowTraffic.SUDDEN_MS + 5_000L).isEmpty())
    }

    @Test
    fun aHairpinIsNotSlowTraffic() {
        // 110 km/h on the straight, 15 km/h round the hairpin for 4 s, then hard on the throttle.
        var w = SlowTraffic.track(SlowTraffic.Watch(), "a", 110.0, 0L)
        for (t in listOf(2_000L, 4_000L, 6_000L)) {
            w = SlowTraffic.track(w, "a", 15.0, t)
            assertTrue(SlowTraffic.slowIds(w, t).isEmpty())
        }
        w = SlowTraffic.track(w, "a", 45.0, 8_000L)
        assertTrue(SlowTraffic.slowIds(w, 60_000L).isEmpty())
    }

    @Test
    fun theFasterYouGoTheFurtherAheadYouAreTold() {
        assertEquals(3000.0, SlowTraffic.warnMeters(70.0)) // 2 minutes is under 3 km
        assertEquals(6667.0, SlowTraffic.warnMeters(200.0), 1.0) // 2 minutes at 200 km/h
        val far = Car("a", "Aisha", 1000.0 + 5000.0, 0.0)
        assertNull(state(mySpeed = 70.0, aisha = far).slowAhead)
        assertEquals("🐢 Aisha has stopped, 5.0 km ahead", state(mySpeed = 200.0, aisha = far).slowAhead?.text)
    }

    @Test
    fun aLiveConvoyTellsTheCarBehind() = kotlinx.coroutines.test.runTest {
        val backend = InMemoryConvoyBackend()
        val meet = SampleMeets.sundayRun(0)
        val route = meet.route
        var now = 1_000_000L
        val a = LiveConvoy("c1", meet, backend, backgroundScope, clock = { now }, myCarId = "a", myName = "Aisha")
        val b = LiveConvoy("c1", meet, backend, backgroundScope, clock = { now }, myCarId = "b", myName = "Ben")
        a.start(); b.start()
        testScheduler.runCurrent()
        // Aisha is 1.5 km up the road, stuck; Ben is still doing about 72 km/h.
        fun drive(seconds: Int) {
            repeat(seconds) {
                b.updateMyPosition(route.pointAt(1000.0 + 20.0 * ((now - 1_000_000L) / 1000)))
                a.updateMyPosition(route.pointAt(2500.0))
                testScheduler.runCurrent()
                now += 1000
            }
        }
        drive(20)
        assertNull(b.state.value.slowAhead) // not long enough yet
        drive(30)
        b.refresh()
        val ahead = b.state.value.slowAhead
        assertEquals("a", ahead?.car?.id)
        assertTrue(ahead!!.text.contains("Aisha has stopped"))
    }
}
