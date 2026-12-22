package com.mekinial.karte.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class BatteryAndSignalTest {
    private val meet = SampleMeets.sundayRun(0)
    private val route = Route(SampleMeets.sundayRunPath)
    private fun at(m: Double) = route.pointAt(m)

    /** Counts what is sent, and fails while [offline] is true. */
    private class FlakyBackend : ConvoyBackend {
        val inner = InMemoryConvoyBackend()
        var offline = false
        var published = 0
        val sent = mutableListOf<String>()
        override suspend fun publish(convoyId: String, update: PositionUpdate) {
            if (offline) error("no signal")
            published++
            inner.publish(convoyId, update)
        }
        override fun positions(convoyId: String): Flow<PositionUpdate> = inner.positions(convoyId)
        override suspend fun send(convoyId: String, message: ConvoyMessage) {
            if (offline) error("no signal")
            sent += message.text
            inner.send(convoyId, message)
        }
        override fun messages(convoyId: String): Flow<ConvoyMessage> = inner.messages(convoyId)
    }

    private fun state(phase: ConvoyPhase = ConvoyPhase.DRIVING, cars: List<Car> = emptyList(), lost: Set<String> = emptySet()) =
        ConvoyState(route, cars, 600.0, phase = phase, signalLostIds = lost, myCarId = "me")

    @Test
    fun sendsLessWhenTogetherOrStoppedAndMoreWhenSpread() {
        val together = state(cars = listOf(Car("a", "A", 1000.0, 60.0), Car("b", "B", 900.0, 60.0)))
        val spread = state(cars = listOf(Car("a", "A", 3000.0, 60.0), Car("b", "B", 900.0, 60.0)))
        assertEquals(SendPacer.NORMAL_MS, SendPacer.intervalMs(together, 60.0))
        assertEquals(SendPacer.STOPPED_MS, SendPacer.intervalMs(together, 0.0))
        assertEquals(SendPacer.URGENT_MS, SendPacer.intervalMs(spread, 60.0))
        assertEquals(SendPacer.GATHERING_MS, SendPacer.intervalMs(state(ConvoyPhase.GATHERING), 0.0))
        assertEquals(SendPacer.URGENT_MS, SendPacer.intervalMs(state(lost = setOf("b")), 60.0))
    }

    @Test
    fun aBigConvoyStaysUnderWhatTheBackendAllows() {
        fun convoy(n: Int, apart: Double) = state(cars = List(n) { Car("c$it", "C$it", 20_000.0 - it * apart, 60.0) })
        assertEquals(SendPacer.URGENT_MS, SendPacer.intervalMs(convoy(10, 1_000.0), 60.0))
        assertEquals(SendPacer.NORMAL_MS, SendPacer.intervalMs(convoy(15, 50.0), 60.0))
        for (n in 2..24) for (apart in listOf(50.0, 800.0)) {
            val perSecond = n * n * 1_000.0 / SendPacer.intervalMs(convoy(n, apart), 90.0)
            assertTrue(perSecond <= 65, "$n cars, $apart m apart: $perSecond messages a second")
        }
        // The biggest convoy a meet takes, also parked: all of them still get through.
        for (n in listOf(30, 40, MeetDraft.MAX_CARS)) assertTrue(n * n * 1_000.0 / SendPacer.intervalMs(convoy(n, 50.0), 0.0) < 90, "$n cars")
        // Also at expressway speed, where 150 m goes by in 6 seconds.
        val pacer = SendPacer()
        pacer.sent(0, at(0.0), 90.0)
        assertFalse(pacer.shouldSend(6_000, at(160.0), 90.0, convoy(20, 50.0)))
        assertTrue(pacer.shouldSend(7_000, at(180.0), 90.0, convoy(20, 50.0)))
    }

    @Test
    fun theOthersHearWithinSecondsThatYouStopped() {
        val together = state(cars = listOf(Car("a", "A", 1000.0, 60.0), Car("b", "B", 900.0, 60.0)))
        val pacer = SendPacer()
        pacer.sent(0, at(0.0), 50.0)
        assertFalse(pacer.shouldSend(2_000, at(20.0), 0.0, together))
        assertTrue(pacer.shouldSend(4_000, at(20.0), 0.0, together))
        pacer.sent(4_000, at(20.0), 0.0)
        // Now they know: only the heartbeat, until you drive on.
        assertFalse(pacer.shouldSend(14_000, at(20.0), 0.0, together))
        assertTrue(pacer.shouldSend(14_000, at(25.0), 15.0, together))
    }

    @Test
    fun aLongDriveSendsAboutAQuarterOfTheFixes() = runTest {
        var now = 0L
        val backend = FlakyBackend()
        val live = LiveConvoy("c1", meet, backend, backgroundScope, clock = { now }, myCarId = "me", myName = "Me")
        live.start()
        runCurrent()
        // 60 s at about 50 km/h, a fix every second: the old code sent all 60.
        repeat(60) { i ->
            now = i * 1_000L
            live.updateMyPosition(at(i * 14.0))
            runCurrent()
        }
        assertTrue(backend.published in 14..17, "sent ${backend.published}")
        // Your own car still moved with every fix.
        assertEquals(59 * 14.0, live.state.value.myCar!!.metersAlongRoute, 1.0)
    }

    @Test
    fun quickCallsWaitForTheSignalAndGoOutInOrder() = runTest {
        var now = 0L
        val backend = FlakyBackend()
        val live = LiveConvoy("c1", meet, backend, backgroundScope, clock = { now }, myCarId = "me", myName = "Me")
        live.start()
        runCurrent()

        backend.offline = true
        live.sendQuickCall("Need fuel")
        live.sendQuickCall("Need a stop")
        runCurrent()
        assertTrue(live.state.value.reconnecting)
        assertEquals(2, live.state.value.queuedMessages)
        assertTrue(live.state.value.connectionNote!!.contains("2 calls"))

        backend.offline = false
        now = 5_000
        live.refresh()
        runCurrent()
        assertEquals(listOf("Need fuel", "Need a stop"), backend.sent)
        assertFalse(live.state.value.reconnecting)
        assertNull(live.state.value.connectionNote)
    }

    @Test
    fun onePositionThatDoesNotGetThroughIsNotNoSignal() = runTest {
        var now = 0L
        val backend = FlakyBackend()
        val live = LiveConvoy("c1", meet, backend, backgroundScope, clock = { now }, myCarId = "me", myName = "Me")
        live.start()
        fun drive(seconds: Int): List<Boolean> = List(seconds / 2) {
            now += 2_000
            live.updateMyPosition(at(500.0 + now / 100.0))
            live.refresh()
            runCurrent()
            live.state.value.connectionLost
        }
        drive(8)
        backend.offline = true
        val one = drive(4) // one send fails
        backend.offline = false
        assertTrue((one + drive(20)).none { it })
        backend.offline = true
        val tunnel = drive(30)
        assertFalse(tunnel[2])
        assertTrue(tunnel.drop(7).all { it }, "$tunnel")
        backend.offline = false
        assertFalse(drive(6).last())
        // A call you just made that didn't go out: you're told at once.
        backend.offline = true
        live.sendQuickCall("Need fuel")
        runCurrent()
        assertTrue(live.state.value.connectionLost)
    }

    @Test
    fun oneLostHeartbeatWhileParkedIsNotNoSignalAndTheCarStaysPut() = runTest {
        var now = 0L
        val backend = FlakyBackend()
        val live = LiveConvoy("c1", meet, backend, backgroundScope, clock = { now }, myCarId = "me", myName = "Me")
        live.start()
        val places = mutableSetOf<Double>()
        repeat(24) { i -> // two minutes at a red light, a fix every 5 s that wanders a few metres
            now += 5_000
            backend.offline = i in 8..11
            live.updateMyPosition(at(500.0 + i % 3 * 2.0), 0.4)
            live.refresh()
            runCurrent()
            assertFalse(live.state.value.connectionLost, "at $now")
            places += live.state.value.myCar!!.metersAlongRoute
        }
        assertEquals(1, places.size)
        assertTrue(backend.published in 5..7, "sent ${backend.published}")
        assertTrue(live.state.value.signalLostIds.isEmpty())
    }

    @Test
    fun aParkedPhoneKeepsSayingItIsThere() = runTest {
        var now = 0L
        val backend = FlakyBackend()
        val live = LiveConvoy("c1", meet, backend, backgroundScope, clock = { now }, myCarId = "me", myName = "Me")
        live.start()
        runCurrent()
        live.updateMyPosition(at(500.0))
        runCurrent()
        // Parked for two minutes: the GPS gives no new fixes, the convoy's 5-second check runs.
        while (now < 120_000) {
            now += 5_000
            live.refresh()
            runCurrent()
        }
        assertEquals(7, backend.published) // the first fix, then one every 20 s
        assertTrue(live.state.value.signalLostIds.isEmpty())
    }

    @Test
    fun everyoneElseGoingQuietMeansYourSignal() {
        val cars = listOf(Car("me", "Me", 1000.0, 50.0), Car("a", "A", 1100.0, 50.0), Car("b", "B", 900.0, 50.0))
        assertTrue(state(cars = cars, lost = setOf("a", "b")).reconnecting)
        // One car in a tunnel is their signal, not yours.
        assertFalse(state(cars = cars, lost = setOf("a")).reconnecting)
    }
}
