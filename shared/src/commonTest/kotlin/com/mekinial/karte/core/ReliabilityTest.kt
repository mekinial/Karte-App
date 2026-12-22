package com.mekinial.karte.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a real drive throws at the convoy: tunnels, wrong clocks, detours, drivers leaving. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReliabilityTest {
    private val meet = SampleMeets.sundayRun(0)
    private val route = Route(SampleMeets.sundayRunPath)
    private fun at(m: Double) = route.pointAt(m)

    /** A point about [meters] east of [p]: off the route, which runs mostly north here. */
    private fun east(p: LatLng, meters: Double) = LatLng(p.lat, p.lng + meters / 111_320.0)

    @Test
    fun aCarThatGoesQuietAtSpeedShowsNoSignalNotStopped() = runTest {
        var now = 0L
        val backend = InMemoryConvoyBackend()
        val me = LiveConvoy("c1", meet, backend, backgroundScope, clock = { now }, myCarId = "me", myName = "Me")
        val other = LiveConvoy("c1", meet, backend, backgroundScope, clock = { now }, myCarId = "you", myName = "You")
        me.start(); other.start()
        runCurrent()
        // About 80 km/h along the route, then into a tunnel: no more fixes.
        repeat(10) { i ->
            now = i * 1_000L
            me.updateMyPosition(at(2_000.0 + i * 22.0), gpsSpeedKmh = 80.0)
            runCurrent()
        }
        repeat(12) {
            now += 5_000
            me.refresh(); other.refresh()
            runCurrent()
        }
        val seen = other.state.value
        assertTrue("me" in seen.signalLostIds, "the car in the tunnel shows as no signal")
        assertFalse("me" in seen.slowCarIds, "and not as a car stopped ahead")
        assertEquals(80.0, seen.cars.first { it.id == "me" }.speedKmh)
    }

    @Test
    fun aParkedCarStillSendsItsHeartbeat() = runTest {
        var now = 0L
        val backend = InMemoryConvoyBackend()
        val me = LiveConvoy("c1", meet, backend, backgroundScope, clock = { now }, myCarId = "me", myName = "Me")
        val other = LiveConvoy("c1", meet, backend, backgroundScope, clock = { now }, myCarId = "you", myName = "You")
        me.start(); other.start()
        runCurrent()
        me.updateMyPosition(at(2_000.0), gpsSpeedKmh = 0.0)
        runCurrent()
        repeat(24) {
            now += 5_000
            me.refresh(); other.refresh()
            runCurrent()
        }
        assertFalse("me" in other.state.value.signalLostIds)
    }

    @Test
    fun theGpsSpeedIsUsedOverAJumpBetweenFixes() = runTest {
        var now = 0L
        val live = LiveConvoy("c1", meet, InMemoryConvoyBackend(), backgroundScope, clock = { now }, myCarId = "me", myName = "Me")
        live.start()
        live.updateMyPosition(at(1_000.0), gpsSpeedKmh = 30.0)
        now = 2_000
        // An 80 m jump in 2 s would read as 144 km/h.
        live.updateMyPosition(at(1_080.0), gpsSpeedKmh = 30.0)
        assertEquals(30.0, live.mySpeedKmh)
        now = 4_000
        live.updateMyPosition(at(1_100.0))
        assertEquals(36.0, live.mySpeedKmh, 0.5) // without one, worked out from the fixes as before
    }

    @Test
    fun aDriverWhoLeavesIsTakenOffTheMapNotShownAsLost() = runTest {
        var now = 0L
        val backend = InMemoryConvoyBackend()
        val leader = LiveConvoy("c1", meet, backend, backgroundScope, clock = { now }, myCarId = "lead", myName = "Aisha", leaderCarId = "lead")
        val ben = LiveConvoy("c1", meet, backend, backgroundScope, clock = { now }, myCarId = "ben", myName = "Ben", leaderCarId = "lead")
        leader.start(); ben.start()
        runCurrent()
        leader.updateMyPosition(at(2_000.0), gpsSpeedKmh = 50.0)
        ben.updateMyPosition(at(1_900.0), gpsSpeedKmh = 50.0)
        runCurrent()
        assertTrue(leader.state.value.cars.any { it.id == "ben" })

        assertFalse(ben.end(), "Ben doesn't lead: it's only him leaving")
        runCurrent()
        val s = leader.state.value
        assertFalse(s.cars.any { it.id == "ben" })
        assertFalse("ben" in s.signalLostIds)
        assertEquals("Ben: Left the convoy", s.messages.first())
        assertFalse(s.isEnded)

        // A position of his still on the way is dropped; one well after means he's back.
        now = 10_000
        backend.publish("c1", PositionUpdate("ben", "Ben", at(1_950.0), 50.0, now))
        runCurrent()
        assertFalse(leader.state.value.cars.any { it.id == "ben" })
        now = 60_000
        backend.publish("c1", PositionUpdate("ben", "Ben", at(1_950.0), 50.0, now))
        runCurrent()
        assertTrue(leader.state.value.cars.any { it.id == "ben" })
    }

    @Test
    fun aPhoneWithASlowClockIsntShownAsLost() = runTest {
        var now = 1_000_000L
        val backend = InMemoryConvoyBackend()
        val live = LiveConvoy("c1", meet, backend, backgroundScope, clock = { now })
        live.start()
        runCurrent()
        // Ben's clock is 2 minutes behind, but his positions arrive now.
        backend.publish("c1", PositionUpdate("b", "Ben", at(1_000.0), 50.0, now - 120_000))
        runCurrent()
        live.refresh()
        assertFalse("b" in live.state.value.signalLostIds)
    }

    @Test
    fun aPositionArrivingLateIsDropped() = runTest {
        val backend = InMemoryConvoyBackend()
        val live = LiveConvoy("c1", meet, backend, backgroundScope, clock = { 10_000L })
        live.start()
        runCurrent()
        backend.publish("c1", PositionUpdate("b", "Ben", at(2_000.0), 50.0, 9_000))
        backend.publish("c1", PositionUpdate("b", "Ben", at(1_900.0), 50.0, 8_000)) // sent earlier, arrived later
        runCurrent()
        assertEquals(2_000.0, live.state.value.cars.single().metersAlongRoute, 5.0)
    }

    @Test
    fun aCarOnADetourKeepsSharingAndIsShownWhereItIs() = runTest {
        var now = 0L
        val backend = InMemoryConvoyBackend()
        val me = LiveConvoy("c1", meet, backend, backgroundScope, clock = { now }, myCarId = "me", myName = "Me")
        val other = LiveConvoy("c1", meet, backend, backgroundScope, clock = { now }, myCarId = "you", myName = "You")
        me.start(); other.start()
        runCurrent()
        me.updateMyPosition(at(3_000.0), gpsSpeedKmh = 50.0)
        runCurrent()
        now = 5_000
        val detour = east(at(3_000.0), 2_000.0)
        assertTrue(route.project(detour).metersOffRoute > 1_000.0)
        assertTrue(me.updateMyPosition(detour, gpsSpeedKmh = 50.0), "2 km off the route is still shared")
        runCurrent()
        val car = other.state.value.cars.first { it.id == "me" }
        assertNotNull(car.offRoute)
        assertEquals("Me · off route", other.state.value.mapLabel(car))
        assertEquals("Me · off route", other.state.value.mapLabels["me"])

        // Back on the route, it's drawn on it again.
        now = 10_000
        me.updateMyPosition(at(3_100.0), gpsSpeedKmh = 50.0)
        runCurrent()
        assertNull(other.state.value.cars.first { it.id == "me" }.offRoute)

        // Far away (gone home), nothing is sent.
        now = 15_000
        assertFalse(me.updateMyPosition(east(at(3_100.0), 30_000.0)))
    }

    @Test
    fun sharingStopsByItselfAfterTheFinish() {
        fun state(leader: Boolean, mine: Double, other: Double) = ConvoyState(
            route, listOf(Car("me", "Me", mine, 0.0), Car("b", "Ben", other, 0.0)), 600.0,
            myCarId = "me", leaderCarId = if (leader) "me" else "x",
        )
        val end = route.lengthMeters
        val driver = ArrivalStop()
        assertFalse(driver.due(state(false, end, end - 5_000), 0))
        assertFalse(driver.due(state(false, end, end - 5_000), ArrivalStop.DRIVER_AFTER_MS - 1))
        assertTrue(driver.due(state(false, end, end - 5_000), ArrivalStop.DRIVER_AFTER_MS))

        // The organiser waits for everyone, so nobody on the road loses the convoy.
        val leader = ArrivalStop()
        assertFalse(leader.due(state(true, end, end - 5_000), 0))
        assertFalse(leader.due(state(true, end, end - 5_000), 60 * 60_000L))
        assertFalse(leader.due(state(true, end, end), 60 * 60_000L))
        assertTrue(leader.due(state(true, end, end), 60 * 60_000L + ArrivalStop.LEADER_AFTER_MS))

        // Not at the finish: never.
        val early = ArrivalStop()
        assertFalse(early.due(state(false, 1_000.0, 900.0), 0))
        assertFalse(early.due(state(false, 1_000.0, 900.0), 10 * 60 * 60_000L))
    }

    @Test
    fun roughOrOldFixesAreDropped() {
        assertTrue(GpsFix.usable(8.0, 500))
        assertTrue(GpsFix.usable(-1.0, 500)) // no accuracy given
        assertFalse(GpsFix.usable(120.0, 500)) // from mobile masts, between tall buildings
        assertFalse(GpsFix.usable(8.0, 60 * 60_000L)) // the phone's last known place, an hour ago
    }
}

class InterruptedTest {
    private class MapStore : KeyValueStore {
        val map = HashMap<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
    }

    @Test
    fun aConvoyClosedMidDriveIsOfferedBackForHalfADay() {
        Interrupted.store = MapStore()
        kotlin.test.assertNull(Interrupted.meetId(0))
        Interrupted.remember("meet-1", 1_000)
        kotlin.test.assertEquals("meet-1", Interrupted.meetId(2_000))
        kotlin.test.assertNull(Interrupted.meetId(1_000 + Interrupted.KEEP_MS + 1))
        Interrupted.forget()
        kotlin.test.assertNull(Interrupted.meetId(2_000))
    }

    @Test
    fun theCarInFrontStaysInFrontBetweenItsPositions() = runTest {
        var now = 1_000_000L
        val backend = InMemoryConvoyBackend()
        val road = (0..200).map { LatLng(1.30 + 0.001 * it, 103.7) }
        val meet = Meet("m", "Run", "Aisha", 0L, Place("Start", road.first()), emptyList(), Place("End", road.last()), maxCars = 8, path = road)
        val me = LiveConvoy("c", meet, backend, backgroundScope, { now }, myCarId = "me", myName = "Me")
        me.start(); runCurrent()
        fun at(m: Double) = meet.route.pointAt(m)
        // 25 m behind Aisha at 90 km/h; she's heard from every 6 s, your own GPS every 2.
        for (t in 0..60 step 2) {
            now = 1_000_000L + t * 1000
            val aisha = 1_000.0 + 25.0 * t
            if (t % 6 == 0) backend.publish("c", PositionUpdate("a", "Aisha", at(aisha), 90.0, now))
            runCurrent()
            me.updateMyPosition(at(aisha - 25), 90.0)
            runCurrent()
            assertEquals("2nd of 2 · Aisha just ahead", me.state.value.orderLine, "after $t s")
            assertEquals(aisha, me.state.value.cars.first { it.id == "a" }.metersAlongRoute, 2.0)
        }
        // Nothing more from her: she's carried on for a few seconds only, never to the finish.
        val last = me.state.value.cars.first { it.id == "a" }.metersAlongRoute
        now += 60_000
        me.refresh()
        assertTrue(me.state.value.cars.first { it.id == "a" }.metersAlongRoute <= last + 25 * 8 + 1)
        backend.publish("c", PositionUpdate("a", "Aisha", at(meet.route.lengthMeters - 50), 90.0, now))
        runCurrent()
        now += 8_000
        me.refresh()
        assertFalse("a" in me.state.value.arrived.map { it.id })
    }

    /** How fast (m/s) the map draws Aisha at any moment, when she sends every 4 s just after your own fix each second. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun kotlinx.coroutines.test.TestScope.drawnSpeeds(speedAt: (Double) -> Double): List<Double> {
        var now = 1_000_000L
        val backend = InMemoryConvoyBackend()
        val road = (0..200).map { LatLng(1.30 + 0.001 * it, 103.7) }
        val meet = Meet("m", "Run", "Aisha", 0L, Place("Start", road.first()), emptyList(), Place("End", road.last()), maxCars = 8, path = road)
        val me = LiveConvoy("c", meet, backend, backgroundScope, { now }, myCarId = "me", myName = "Me")
        me.start(); runCurrent()
        val motion = MapMotion()
        val drawn = ArrayList<Double>()
        var aisha = 1_000.0
        for (i in 0 until 60 * 20) { // a minute, 20 frames a second
            val t = i / 20.0
            now = 1_000_000L + i * 50L
            aisha += speedAt(t) / 20
            if (i % 20 == 0) me.updateMyPosition(meet.route.pointAt(500 + 20 * t), 72.0)
            if (i % 80 == 5) backend.publish("c", PositionUpdate("a", "Aisha", meet.route.pointAt(aisha), speedAt(t) * 3.6, now))
            runCurrent()
            motion.frame(me.state.value, now).meters["a"]?.let { drawn += it }
        }
        return drawn.zipWithNext { a, b -> (b - a) * 20 }.drop(10 * 20)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun carsAreDrawnMovingSteadilyWhateverYourOwnFixesDo() = runTest {
        val steady = drawnSpeeds { 20.0 }
        assertTrue(steady.all { it in 18.0..22.0 }, "from ${steady.min()} to ${steady.max()}")
        // Speeding up and slowing down between 17 and 27 m/s, as in traffic.
        val varied = drawnSpeeds { 22 + 5 * kotlin.math.sin(it / 3) }
        assertTrue(varied.all { it in 5.0..40.0 }, "from ${varied.min()} to ${varied.max()}")
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aCarDrivingBackIsNotCarriedTheWrongWay() = runTest {
        var now = 1_000_000L
        val backend = InMemoryConvoyBackend()
        val road = (0..200).map { LatLng(1.30 + 0.001 * it, 103.7) }
        val meet = Meet("m", "Run", "Aisha", 0L, Place("Start", road.first()), emptyList(), Place("End", road.last()), maxCars = 8, path = road)
        val me = LiveConvoy("c", meet, backend, backgroundScope, { now }, myCarId = "me", myName = "Me")
        me.start(); runCurrent()
        for ((i, at) in listOf(3_000.0, 2_940.0, 2_880.0).withIndex()) {
            now = 1_000_000L + i * 4_000L
            backend.publish("c", PositionUpdate("a", "Aisha", meet.route.pointAt(at), 54.0, now)); runCurrent()
        }
        now += 4_000
        me.refresh()
        assertEquals(2_880.0, me.state.value.cars.first { it.id == "a" }.metersAlongRoute, 2.0)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aFixHandedOverLateIsNotASuddenStop() = runTest {
        for (measured in listOf(true, false)) {
            var now = 1_000_000L
            val me = LiveConvoy("c", SampleMeets.sundayRun(0), InMemoryConvoyBackend(), backgroundScope, { now }, myCarId = "me", myName = "Me")
            me.start(); runCurrent()
            // Firm braking for a light, 50 to 9 km/h in 3.8 s (3 m/s²); the first fix reached the app 0.6 s late.
            for ((ms, age, kmh) in listOf(Triple(600L, 600L, 50.0), Triple(3_800L, 0L, 9.0))) {
                now = 1_000_000L + ms
                me.updateMyPosition(me.state.value.route.pointAt(1_000.0), kmh, if (measured) age else 0L)
            }
            runCurrent()
            assertEquals(measured, me.state.value.suddenStops.isEmpty())
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aPhoneWhoseFastClockIsPutRightKeepsMovingOnTheMap() = runTest {
        var now = 10_000_000L
        val backend = InMemoryConvoyBackend()
        val meet = SampleMeets.sundayRun(0)
        val me = LiveConvoy("c", meet, backend, backgroundScope, { now }, myCarId = "me", myName = "Me")
        me.start(); runCurrent()
        suspend fun aisha(at: Double, clock: Long) { backend.publish("c", PositionUpdate("a", "Aisha", meet.route.pointAt(at), 0.0, clock)); runCurrent() }
        fun shown() = me.state.value.cars.first { it.id == "a" }.metersAlongRoute
        aisha(1_000.0, now + 300_000) // five minutes fast
        now += 4_000
        aisha(1_100.0, now) // put right
        assertEquals(1_100.0, shown(), 2.0)
        now += 4_000
        aisha(1_050.0, now - 6_000) // really late
        assertEquals(1_100.0, shown(), 2.0)
    }

    /** Anyone in the convoy could send anything: a bug, an old app, or on purpose. It must never crash the others. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun nonsenseFromAnotherPhoneNeverCrashesOrBreaksTheMap() = runTest {
        val random = kotlin.random.Random(11)
        val odd = listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -1e308, 1e308, -5.0, 0.0, 90.0, 180.0, 400.0)
        val texts = listOf("", "|", "||", "⚠️ Stopped suddenly|NaN", "⚠️ Stopped suddenly|1e400", "x|-3", "a|POLICE|1e308", "a|HAZARD|500", "SEDAN:", ":::", "\u0000", "👩‍👩‍👧".repeat(400), "⚠️ Stopped suddenly|900")
        val times = listOf(Long.MIN_VALUE, -1L, 0L, 1_000_000L, Long.MAX_VALUE)
        val kinds = ConvoyMessage.KINDS.filter { it != ConvoyMessage.END } + listOf("", "future_kind")
        val ids = listOf("", "a", "b", "me", "a,b|c", "x".repeat(5_000))
        var now = 1_000_000L
        val backend = InMemoryConvoyBackend()
        val meet = SampleMeets.sundayRun(0)
        val me = LiveConvoy("c", meet, backend, backgroundScope, { now }, myCarId = "me", myName = "Me", leaderCarId = "a", maxGapSeconds = 90.0)
        me.start(); runCurrent()
        val motion = MapMotion()
        val announcer = NoteAnnouncer()
        repeat(4_000) { i ->
            now += random.nextLong(0, 3_000)
            fun number(sane: Double) = if (random.nextInt(3) == 0) odd.random(random) else sane
            if (random.nextBoolean()) {
                val at = meet.route.pointAt(random.nextDouble() * meet.route.lengthMeters)
                backend.publish("c", PositionUpdate(ids.random(random), texts.random(random), LatLng(number(at.lat), number(at.lng)), number(60.0), if (random.nextBoolean()) now else times.random(random)))
            } else {
                backend.send("c", ConvoyMessage(texts.random(random), texts.random(random), if (random.nextBoolean()) now else times.random(random), kinds.random(random), ids.random(random)))
            }
            if (i % 5 == 0) me.updateMyPosition(meet.route.pointAt(i * 4.0), 50.0)
            if (i % 9 == 0) me.refresh()
            runCurrent()
            val s = me.state.value
            announcer.fresh(s, now)
            listOf(s.statusTitle, s.statusDetail, s.leaderPrompt, s.myPrompt, s.orderLine, s.driveNotes, s.mapLabels, s.bendLines, s.routeMarkers, s.convoyLine).toString()
            assertTrue(s.cars.all { it.metersAlongRoute in 0.0..meet.route.lengthMeters && it.speedKmh.isFinite() }, "after $i")
            val frame = motion.frame(s, now)
            assertTrue(frame.meters.values.all { it.isFinite() } && frame.camera!!.let { it.zoom.isFinite() && it.center.lat.isFinite() }, "after $i")
        }
        assertFalse(me.state.value.isEnded)
    }
}
