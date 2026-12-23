package com.mekinial.karte.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MapMotionTest {
    private val route = Route(SampleMeets.sundayRunPath)

    private fun state(vararg cars: Car) = ConvoyState(route, cars.toList(), 600.0, phase = ConvoyPhase.DRIVING)

    /** Updates once a second at 20 m/s, sampled at 60 frames a second: returns the drawn positions. */
    private fun drive(motion: MapMotion, seconds: Int, speed: Double = 20.0, start: Double = 1000.0): List<Double> {
        val drawn = ArrayList<Double>()
        var s = state(Car("a", "Aisha", start, speed * 3.6))
        for (frame in 0..seconds * 60) {
            val ms = frame * 1000L / 60
            if (frame % 60 == 0) s = state(Car("a", "Aisha", start + speed * frame / 60, speed * 3.6))
            drawn += motion.frame(s, ms).meters.getValue("a")
        }
        return drawn
    }

    @Test
    fun carsKeepMovingBetweenUpdatesWithoutHopping() {
        val drawn = drive(MapMotion(), 10)
        val steps = drawn.zipWithNext { a, b -> b - a }.drop(150) // once it has its pace
        // 20 m/s at 60 frames a second is a third of a metre a frame: no frame stands still or leaps.
        assertTrue(steps.all { it > 0.2 && it < 0.5 }, "steps from ${steps.min()} to ${steps.max()}")
    }

    @Test
    fun anotherDriversCarNeverStandsStillBetweenItsPositions() {
        // A phone sends every 4 s when the convoy is together, or 6 when its next fix comes just too early.
        val motion = MapMotion()
        val sends = listOf(0, 4, 8, 14, 18, 24, 28, 32, 38, 42)
        val drawn = (0..42 * 60).map { frame ->
            val at = sends.last { it * 60 <= frame }
            motion.frame(state(Car("a", "Aisha", 1000 + 20.0 * at, 72.0)), frame * 1000L / 60).meters.getValue("a")
        }
        val steps = drawn.zipWithNext { a, b -> b - a }.drop(8 * 60)
        assertTrue(steps.all { it > 0.2 && it < 0.5 }, "steps from ${steps.min()} to ${steps.max()}")
    }

    @Test
    fun aCarThatHasStoppedIsNotDrawnPastWhereItStopped() {
        val motion = MapMotion()
        for (at in listOf(0, 4, 8)) motion.frame(state(Car("a", "Aisha", 1000 + 14.0 * at, 50.0)), at * 1000L)
        val stopped = state(Car("a", "Aisha", 1130.0, 0.0))
        val drawn = (12_000L..30_000L step 100).map { motion.frame(stopped, it).meters.getValue("a") }
        assertEquals(1130.0, drawn.last(), 0.1)
        // Drawn up to 40 m too far, it rolls back at 8 m/s: there within 5 s.
        assertTrue(drawn.drop(50).all { it in 1129.9..1130.1 }, "up to ${drawn.max()}")
        assertTrue(drawn.zipWithNext { a, b -> a - b }.max() * 10 < 8.1)
    }

    @Test
    fun aCarBrakingForALightDoesNotOvershootFarOrJumpBack() {
        // 60 km/h, down to 15 at the third position, then standing 6 m further on.
        val motion = MapMotion()
        val sent = listOf(Triple(0, 1000.0, 60.0), Triple(4, 1066.0, 60.0), Triple(8, 1108.0, 15.0), Triple(12, 1114.0, 0.0))
        val drawn = (0..20 * 60).map { frame ->
            val (_, m, kmh) = sent.last { it.first * 60 <= frame }
            motion.frame(state(Car("a", "Aisha", m, kmh)), frame * 1000L / 60).meters.getValue("a")
        }
        assertTrue(drawn.max() < 1114 + 25, "up to ${drawn.max() - 1114} m too far")
        val back = drawn.zipWithNext { a, b -> a - b }.max() * 60
        assertTrue(back < 15, "back at $back m a second")
        assertEquals(1114.0, drawn.last(), 0.1)
    }

    @Test
    fun aCarThatGoesQuietStopsRatherThanDrivingOn() {
        val motion = MapMotion()
        for (at in listOf(0, 4, 8)) motion.frame(state(Car("a", "Aisha", 1000 + 20.0 * at, 72.0)), at * 1000L)
        val last = state(Car("a", "Aisha", 1160.0, 72.0))
        assertTrue(motion.frame(last, 60_000).meters.getValue("a") <= 1160 + 20 * 6.1)
    }

    @Test
    fun carsStayCloseToWhereTheyReallyAre() {
        val drawn = drive(MapMotion(), 10)
        val truth = (0..600).map { 1000 + 20.0 * it / 60 }
        val worst = drawn.zip(truth).drop(150).maxOf { (d, t) -> abs(d - t) }
        assertTrue(worst < 25, "up to $worst m off")
    }

    @Test
    fun aCarThatStopsComesToRestWhereItStopped() {
        val motion = MapMotion()
        drive(motion, 5)
        val stopped = state(Car("a", "Aisha", 1100.0, 0.0))
        for (frame in 0..300) motion.frame(stopped, 5000L + frame * 1000L / 60)
        assertEquals(1100.0, motion.frame(stopped, 10_100).meters.getValue("a"), 0.5)
    }

    @Test
    fun aLongJumpIsShownAtOnce() {
        val motion = MapMotion()
        motion.frame(state(Car("a", "Aisha", 1000.0, 70.0)), 0)
        assertEquals(4000.0, motion.frame(state(Car("a", "Aisha", 4000.0, 70.0)), 1000).meters.getValue("a"), 0.01)
    }

    @Test
    fun theCameraTurnsGraduallyNotAllAtOnce() {
        val motion = MapMotion()
        val first = motion.frame(state(Car("a", "Aisha", 1000.0, 0.0)), 0).camera!!.heading!!
        val target = MapMotion().frame(state(Car("a", "Aisha", 6000.0, 0.0)), 0).camera!!.heading!!
        val next = motion.frame(state(Car("a", "Aisha", 6000.0, 0.0)), 16).camera!!.heading!!
        val turn = abs(((target - first + 540) % 360) - 180)
        val moved = abs(((next - first + 540) % 360) - 180)
        assertTrue(turn > 10, "pick a test spot where the road turns")
        assertTrue(moved < turn / 4, "turned $moved of $turn degrees in one frame")
    }

    @Test
    fun pointsAlongTheRouteAreUnchanged() {
        // The binary search finds the same points as walking the route did.
        val d = route.lengthMeters
        for (i in 0..50) {
            val at = d * i / 50
            val p = route.pointAt(at)
            assertTrue(abs(route.project(p).metersAlong - at) < 1.0, "at $at m")
        }
    }

    @Test
    fun aPieceOfTheRouteHasEveryPointInBetween() {
        val d = route.lengthMeters
        for ((from, to) in listOf(0.0 to d, 1_000.0 to 5_000.0, -50.0 to 300.0, d - 200 to d + 200, 700.0 to 702.0)) {
            val line = route.slice(from, to)
            val a = from.coerceAtLeast(0.0); val b = to.coerceAtMost(d)
            val inside = route.points.filterIndexed { i, _ -> i > 0 && route.points.take(i + 1).zipWithNext { p, q -> distanceMeters(p, q) }.sum().let { it > a && it < b - 1e-6 } }
            assertEquals(listOf(route.pointAt(a)) + inside + route.pointAt(b), line)
        }
        assertTrue(route.slice(500.0, 500.5).isEmpty())
    }

    @Test
    fun withNoCarsYetTheWholeRouteShows() {
        val meet = SampleMeets.sundayRun(0)
        val camera = assertNotNull(MapMotion().frame(CarIdle.stateFor(meet), 0).camera)
        val route = meet.route.points
        assertTrue(camera.center.lat in route.minOf { it.lat }..route.maxOf { it.lat })
        assertTrue(camera.zoom in 9.0..12.0, "about 18 km across: ${camera.zoom}")
        // No meet either: Singapore, not the whole world.
        assertEquals(10.5, assertNotNull(MapMotion().frame(CarIdle.stateFor(null), 0).camera).zoom)
    }

    /** Two cars [gap] metres apart at [speed] m/s, 60 frames a second, an update a second; [look] sees every frame. */
    private fun convoy(motion: MapMotion, seconds: Int, speed: Double = 25.0, gap: Double = 80.0, look: (MapMotion.Frame) -> Unit) {
        var s = state()
        for (frame in 0..seconds * 60) {
            val at = 2000 + speed * frame / 60
            if (frame % 60 == 0) s = state(Car("a", "Aisha", at, speed * 3.6), Car("b", "Ben", at - gap, speed * 3.6))
            look(motion.frame(s, frame * 1000L / 60))
        }
    }

    @Test
    fun theLongLinesAreRedrawnOnlyWhenTheirEndsHaveVisiblyMoved() {
        var ahead = 0
        var driven = 0
        var cars = 0
        convoy(MapMotion(), 60) {
            if (it.drawAhead) ahead++
            if (it.drawDriven) driven++
            if (it.drawCars) cars++
        }
        // 3,601 frames at 90 km/h: each line used to be handed to the map on every one of them.
        assertTrue(ahead in 5..240, "ahead $ahead times")
        assertTrue(driven in 5..360, "driven $driven times")
        assertTrue(cars > 3000, "the cars still glide: $cars")
    }

    @Test
    fun noRoadShowsBareBetweenTheLines() {
        // What the map shows: the lines as last handed over, against where the cars are now.
        var driven = 0.0
        var from = 0.0
        var to = 0.0
        var ahead = 0.0
        for (gap in listOf(0.0, 80.0, 900.0)) convoy(MapMotion(), 20, gap = gap) { f ->
            val front = f.meters.values.max()
            val tail = f.meters.values.min()
            if (f.drawDriven) driven = tail
            if (f.drawConvoy) { from = tail; to = front }
            if (f.drawAhead) ahead = front
            // A line may end short of its car, or run past it, by less than half a car on the screen (about 10 points zoomed out).
            val camera = assertNotNull(f.camera)
            val slack = 7 * 40_075_000 * cos(camera.center.lat * PI / 180) / 512 / 2.0.pow(camera.zoom)
            for ((name, end, car) in listOf(Triple("driven", driven, tail), Triple("from", from, tail), Triple("to", to, front))) {
                assertTrue(abs(end - car) < slack, "$name is ${end - car} m from its car, of $slack")
            }
            assertTrue(ahead <= front + slack && ahead >= tail - slack, "ahead starts at $ahead, cars $tail to $front")
            assertTrue(ahead <= to + 1e-6, "the convoy's line reaches the road ahead")
            assertTrue(from <= driven + slack, "between the driven road and the convoy only what the last car hides")
        }
    }

    @Test
    fun onceStoppedNothingIsDrawnAgain() {
        val motion = MapMotion()
        convoy(motion, 10) {}
        val stopped = state(Car("a", "Aisha", 2250.0, 0.0), Car("b", "Ben", 2170.0, 0.0))
        var camera: MapMotion.Camera? = null
        var moves = 0
        for (frame in 0..60 * 60) {
            val f = motion.frame(stopped, 10_100 + frame * 1000L / 60)
            val next = assertNotNull(f.camera)
            if (MapMotion.isVisibleMove(camera, next)) { camera = next; if (frame > 40 * 60) moves++ }
            if (frame > 10 * 60) assertTrue(!f.drawCars && !f.drawDriven && !f.drawConvoy && !f.drawAhead, "frame $frame")
        }
        assertEquals(0, moves, "the map rests at a red light")
    }

    @Test
    fun aNewStyleOrNewLabelsAreDrawnStraightAway() {
        val motion = MapMotion()
        val s = state(Car("a", "Aisha", 2250.0, 0.0))
        assertTrue(motion.frame(s, 0).let { it.drawCars && it.drawAhead && it.drawDriven && it.drawConvoy })
        assertTrue(motion.frame(s, 16).let { !it.drawCars && !it.drawAhead })
        motion.redrawCars()
        assertTrue(motion.frame(s, 32).let { it.drawCars && !it.drawAhead })
        motion.redrawAll()
        assertTrue(motion.frame(s, 48).let { it.drawCars && it.drawAhead && it.drawDriven && it.drawConvoy })
        // Setting off, or an end: the lines change at once.
        assertTrue(motion.frame(s.copy(phase = ConvoyPhase.ENDED), 64).let { it.drawCars && it.drawAhead && it.drawDriven && it.drawConvoy })
    }

    @Test
    fun onlyMovesThatShowMoveTheMap() {
        val at = MapMotion.Camera(LatLng(1.3, 103.8), 16.0, 50.0, 90.0)
        assertTrue(MapMotion.isVisibleMove(null, at))
        assertTrue(!MapMotion.isVisibleMove(at, at.copy(center = LatLng(1.3000005, 103.8)))) // 5 cm
        assertTrue(MapMotion.isVisibleMove(at, at.copy(center = LatLng(1.30001, 103.8)))) // 1 m
        assertTrue(!MapMotion.isVisibleMove(at.copy(heading = 359.995), at.copy(heading = 0.005)))
        assertTrue(MapMotion.isVisibleMove(at, at.copy(heading = 91.0)))
        assertTrue(MapMotion.isVisibleMove(at, at.copy(heading = null)))
        assertTrue(MapMotion.isVisibleMove(at, at.copy(zoom = 16.01)))
    }
}
