package com.mekinial.karte.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The other cars between their positions, and whatever else can arrive from another phone. */
class OtherCarsTest {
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

    /** Going back for someone: a minute up the road, then two back, your own car (a fix a second) or another's (every 4 s). */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aCarDrivingBackIsDrawnWhereItIs() = runTest {
        for (kmh in listOf(12.0, 50.0, 70.0, 100.0)) for (mine in listOf(true, false)) {
            var now = 1_000_000L
            val backend = InMemoryConvoyBackend()
            val road = (0..400).map { LatLng(1.30 + 0.001 * it, 103.7) }
            val meet = Meet("m", "Run", "Aisha", 0L, Place("Start", road.first()), emptyList(), Place("End", road.last()), maxCars = 8, path = road)
            val me = LiveConvoy("c", meet, backend, backgroundScope, { now }, myCarId = "me", myName = "Me")
            me.start(); runCurrent()
            val motion = MapMotion()
            val random = kotlin.random.Random(3)
            val every = if (mine) 1 else 4
            for (t in 0..180) {
                val at = 10_000 + kmh / 3.6 * (if (t <= 60) t else 120 - t)
                now = 1_000_000L + t * 1_000L
                if (t % every == 0) {
                    val fix = meet.route.pointAt(at + random.nextDouble(-1.0, 1.0))
                    if (mine) me.updateMyPosition(fix, kmh) else backend.publish("c", PositionUpdate("a", "Aisha", fix, kmh, now))
                }
                me.refresh() // as your own fixes do, once a second
                runCurrent()
                val s = me.state.value
                val id = if (mine) "me" else "a"
                val drawn = motion.frame(s, now).meters.getValue(id)
                val shown = s.cars.first { it.id == id }.metersAlongRoute
                // Turning round takes a few seconds to show; after that it follows closely.
                val off = if (t in 60..80) 12.0 * kmh / 3.6 else 6 + kmh / 3.6 * 0.6
                if (t > 10) assertTrue(kotlin.math.abs(drawn - at) < off, "$kmh km/h, mine: $mine, after $t s drawn ${drawn - at} m off")
                if (t > 80) assertTrue(kotlin.math.abs(shown - at) < 6, "$kmh km/h, mine: $mine, after $t s placed ${shown - at} m off")
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aCarThatBackedUpAndBrakedIsDrawnWhereItStopped() = runTest {
        var now = 1_000_000L
        val backend = InMemoryConvoyBackend()
        val road = (0..400).map { LatLng(1.30 + 0.001 * it, 103.7) }
        val meet = Meet("m", "Run", "Aisha", 0L, Place("Start", road.first()), emptyList(), Place("End", road.last()), maxCars = 8, path = road)
        val me = LiveConvoy("c", meet, backend, backgroundScope, { now }, myCarId = "me", myName = "Me")
        me.start(); runCurrent()
        val motion = MapMotion()
        // Back at 50 km/h, a position every 4 s; braking before the last one, which says 4 km/h.
        val sent = mapOf(0 to (10_000.0 to 50.0), 4 to (9_944.0 to 50.0), 8 to (9_888.0 to 50.0), 12 to (9_832.0 to 50.0), 16 to (9_800.0 to 4.0))
        for (t in 0..30) {
            now = 1_000_000L + t * 1_000L
            sent[t]?.let { (at, kmh) -> backend.publish("c", PositionUpdate("a", "Aisha", meet.route.pointAt(at), kmh, now)) }
            me.refresh()
            runCurrent()
            val drawn = motion.frame(me.state.value, now).meters.getValue("a")
            if (t >= 20) assertEquals(9_800.0, drawn, 3.0, "after $t s")
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aJumpToTheOtherLegOfTheRouteIsNotDrivingBack() = runTest {
        var now = 1_000_000L
        val backend = InMemoryConvoyBackend()
        val road = (0..400).map { LatLng(1.30 + 0.001 * it, 103.7) }
        val meet = Meet("m", "Run", "Aisha", 0L, Place("Start", road.first()), emptyList(), Place("End", road.last()), maxCars = 8, path = road)
        val me = LiveConvoy("c", meet, backend, backgroundScope, { now }, myCarId = "me", myName = "Me")
        me.start(); runCurrent()
        for (at in listOf(9_000.0, 6_000.0)) {
            now += 4_000
            backend.publish("c", PositionUpdate("a", "Aisha", meet.route.pointAt(at), 60.0, now)); runCurrent()
        }
        assertEquals(60 / 3.6, me.state.value.cars.first { it.id == "a" }.pace!!, 0.01)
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
