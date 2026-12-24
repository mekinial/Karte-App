package com.mekinial.karte.core

import kotlinx.datetime.TimeZone
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CarAndLockScreenTest {
    private val hour = 60 * 60_000L
    private val now = 1_800_000_000_000L // Friday 15 January 2027, 4 pm in Singapore
    private val zone = TimeZone.of("Asia/Singapore")
    private fun meet(id: String, startsAt: Long) = SampleMeets.sundayRun(startsAt).copy(id = id, title = "Run $id", demo = false)

    // A straight road due east.
    private val route = Route(listOf(LatLng(1.30, 103.60), LatLng(1.30, 103.90)))
    private val driving = ConvoyState(
        route,
        listOf(Car("a", "Aisha", 7300.0, 60.0), Car("me", "Kai", 7000.0, 60.0), Car("d", "Dev", 6800.0, 60.0)),
        600.0,
        title = "Sunday run",
        myCarId = "me",
        leaderCarId = "a",
    )
    private val split = driving.copy(cars = driving.cars.map { if (it.id == "d") it.copy(metersAlongRoute = 4000.0) else it })

    @Test
    fun theLockScreenSaysHowTheConvoyIsAndNamesNobody() {
        val states = listOf(
            driving to "Together · 2nd of 3",
            split to "1 car cut off",
            driving.copy(phase = ConvoyPhase.GATHERING, checkedInIds = setOf("a")) to "Gathering · 1 of 3 here",
            driving.copy(connectionLost = true) to "No signal",
            split.copy(connectionLost = true) to "No signal",
            driving.copy(phase = ConvoyPhase.GATHERING, cars = emptyList()) to "Joining",
            driving.copy(phase = ConvoyPhase.ENDED) to "Convoy ended",
            driving.copy(cars = driving.cars.map { it.copy(metersAlongRoute = route.lengthMeters) }) to "All arrived",
            driving.copy(myCarId = null) to "Together",
        )
        for ((state, words) in states) {
            val glance = Glance.ofConvoy(state)
            assertEquals(words, glance.title)
            assertEquals("Sunday run", glance.line)
            for (name in listOf("Aisha", "Dev", "Kai")) assertFalse(name in glance.title + glance.line, glance.title)
        }
        assertEquals(ConvoyTone.TOGETHER, driving.tone)
        assertEquals(ConvoyTone.SPLIT, split.tone)
        assertEquals(ConvoyTone.QUIET, split.copy(connectionLost = true).tone)
    }

    @Test
    fun withNoConvoyItSaysYourNextMeet() {
        val soon = meet("soon", now + 15 * hour)
        val glance = Glance.ofMeet(soon, now, zone)
        assertEquals("Run soon", glance.title)
        assertEquals("Tomorrow 7 am · ${soon.meetingPoint.name}", glance.line)
        assertEquals("soon", glance.meetId)
        assertEquals(soon.startsAtEpochMs, glance.startsAtEpochMs)
        assertEquals(Glance.NO_MEET, Glance.ofMeet(null, now, zone).title)

        val meets = listOf(meet("later", now + 48 * hour), soon, meet("gone", now - 2 * hour), meet("late", now - hour / 2), meet("maybe", now + hour), SampleMeets.sundayRun(now + hour))
        assertEquals(listOf("late", "soon", "later"), Glance.nextMeets(meets, now) { it.id != "maybe" }.map { it.id })
    }

    @Test
    fun aMeetStartsFromTheCarOnlyCloseToItsTimeAndOnline() {
        assertTrue(CarIdle.canStart(meet("a", now + 2 * hour), now))
        assertTrue(CarIdle.canStart(meet("a", now - hour), now))
        assertFalse(CarIdle.canStart(meet("a", now + 4 * hour), now))
        assertFalse(CarIdle.canStart(meet("a", now + hour).copy(savedCopy = true), now))
        assertEquals("Next: Run a, today 5 pm.", CarIdle.note(meet("a", now + hour), now, zone, canStart = true))
        assertEquals("Next: Run a, today 5 pm. Start it on your phone.", CarIdle.note(meet("a", now + hour), now, zone))
    }

    @Test
    fun turnsFromEitherPhonesNames() {
        assertEquals(Turn.SLIGHT_LEFT, Turn.of("TURN", "SLIGHT_LEFT"))
        assertEquals(Turn.SLIGHT_LEFT, Turn.of("turn", "slightLeft"))
        assertEquals(Turn.U_TURN, Turn.of("turn", "uTurn"))
        assertEquals(Turn.ROUNDABOUT, Turn.of("ROUNDABOUT_TURN", "LEFT"))
        assertEquals(Turn.ARRIVE, Turn.of("arrive", "right"))
        assertEquals(Turn.STRAIGHT, Turn.of(null, null))
    }

    @Test
    fun theReportPicturesGiveWayOnlyToSomethingNew() {
        val stop = SuddenStop("a", "Aisha", 7300.0, now)
        val stopped = driving.copy(suddenStops = listOf(stop))
        assertTrue(CarCall.inTheWay(driving, stopped), "a car ahead stops while they're open")
        assertFalse(CarCall.inTheWay(driving, driving))
        assertFalse(CarCall.inTheWay(stopped, stopped), "reporting why that car stopped")
        assertFalse(CarCall.inTheWay(stopped, driving), "it drives on")
        assertTrue(CarCall.inTheWay(stopped, driving.copy(suddenStops = listOf(stop.copy(atEpochMs = now + 60_000)))), "it stops again")
        assertTrue(CarCall.inTheWay(driving, driving.copy(phase = ConvoyPhase.ENDED)))
    }

    @Test
    fun aConvoyThatCouldNotStartSaysWhy() {
        val failed = ConvoyState(route, emptyList(), 600.0, phase = ConvoyPhase.ENDED, messages = listOf("Couldn't join the live convoy: no connection"))
        assertEquals("Couldn't join the live convoy: no connection", failed.startProblem)
        assertNull(driving.copy(phase = ConvoyPhase.ENDED, messages = listOf("Dev: need fuel")).startProblem, "a drive that ended")
        assertNull(failed.copy(phase = ConvoyPhase.GATHERING, messages = listOf("Joining the convoy…")).startProblem, "still joining")
    }

    /** Runs the map for a few seconds, so the camera has settled. */
    private fun camera(followMe: Boolean, state: ConvoyState, height: Double = 400.0): MapMotion.Camera {
        val motion = MapMotion().also {
            it.followMe = followMe
            it.viewHeight = height
        }
        var last: MapMotion.Camera? = null
        for (ms in 0L..6_000L step 50) last = motion.frame(state, ms).camera
        return last!!
    }

    @Test
    fun theCarMapFollowsYouWithTheRoadAhead() {
        val stopped = split.copy(cars = split.cars.map { it.copy(speedKmh = 0.0) })
        val mine = camera(true, stopped)
        val whole = camera(false, stopped)
        assertTrue(mine.zoom > whole.zoom + 1, "closer than the whole convoy: ${mine.zoom} and ${whole.zoom}")
        val me = route.pointAt(7000.0)
        val ahead = distanceMeters(me, mine.center)
        assertTrue(mine.center.lng > me.lng && ahead in 50.0..300.0, "looks $ahead m up the road")
        assertTrue(abs(mine.center.lat - me.lat) < 0.0001, "straight up the road")
        assertTrue(abs(mine.heading!! - 90) < 1)
        // Faster: further out, so more of the road shows.
        val fast = camera(true, split.copy(cars = split.cars.map { it.copy(speedKmh = 100.0) }))
        assertTrue(fast.zoom < mine.zoom - 1)
    }

    @Test
    fun yourCarStaysInViewWhileSettingOff() {
        // From the meeting point to expressway speed, a new position every second, at the practice drive's pace.
        val motion = MapMotion().also {
            it.followMe = true
            it.viewHeight = 200.0
        }
        var meters = 1000.0
        var kmh = 0.0
        var lowest = 0.0
        var state = driving.copy(phase = ConvoyPhase.GATHERING)
        for (ms in 0L..40_000L step 16) {
            if (ms % 992 == 0L) {
                if (ms > 5_000) kmh = minOf(100.0, kmh + 15)
                meters += kmh / 3.6 * 4
                state = driving.copy(
                    phase = if (ms > 5_000) ConvoyPhase.DRIVING else ConvoyPhase.GATHERING,
                    cars = listOf(Car("a", "Aisha", meters + 100, kmh), Car("me", "Kai", meters, kmh), Car("d", "Dev", meters - 100, kmh)),
                )
            }
            val frame = motion.frame(state, ms)
            val camera = frame.camera!!
            if (ms < 5_000 || camera.heading == null) continue
            // How far below the middle your car is drawn, as a share of the map's height.
            val metersPerPoint = 40_075_000.0 / 512 / 2.0.pow(camera.zoom)
            val back = (camera.center.lng - route.pointAt(frame.meters.getValue("me")).lng) * 111_320 / metersPerPoint * cos(camera.pitch * PI / 180)
            lowest = maxOf(lowest, back / 200)
        }
        assertTrue(lowest < 0.25, "your car at $lowest below the middle")
    }

    @Test
    fun theWholeConvoyFitsShortCarScreens() {
        for (height in listOf(150.0, 196.0, 300.0, 600.0)) for (gap in listOf(100.0, 450.0, 850.0, 2_000.0, 8_000.0)) for (kmh in listOf(0.0, 60.0, 100.0)) {
            val back = 1_000.0
            val state = driving.copy(cars = listOf(Car("a", "Aisha", back + gap, kmh), Car("d", "Dev", back, kmh)))
            val motion = MapMotion().also { it.viewHeight = height }
            var frame = motion.frame(state, 0)
            for (ms in 50L..15_000L step 50) frame = motion.frame(state, ms)
            val camera = frame.camera!!
            val tilt = camera.pitch * PI / 180
            val point = 40_075_000 * cos(camera.center.lat * PI / 180) / 512 / 2.0.pow(camera.zoom)
            // Where each car is on the screen, in points above the middle, as the tilted map draws it (this road runs straight east).
            fun up(meters: Double): Double {
                val ground = (route.pointAt(meters).lng - camera.center.lng) * 111_320 * cos(camera.center.lat * PI / 180) / point
                val eye = height * 1.5
                return eye * ground * cos(tilt) / (eye + ground * sin(tilt))
            }
            val seen = "screen $height, gap $gap, $kmh km/h, zoom ${camera.zoom}"
            assertTrue(up(frame.meters.getValue("a")) < height / 2 - 20, "front car: $seen")
            assertTrue(up(frame.meters.getValue("d")) > -height / 2 + 20, "back car: $seen")
        }
    }

    @Test
    fun watchingOrGatheringTheCarMapShowsEveryone() {
        for (state in listOf(split.copy(myCarId = null), split.copy(phase = ConvoyPhase.GATHERING))) {
            assertEquals(camera(false, state), camera(true, state))
        }
    }

    @Test
    fun theFirstSixCallsAreTheOnesNeededMost() {
        assertEquals(listOf("Police", "Hazard", "Accident", "Roadworks", "Pulled over", "Need fuel"), CarCall.entries.take(6).map { it.label })
        assertEquals("Police reported to the convoy", CarCall.POLICE.told)
        assertNull(CarCall.entries.firstOrNull { !it.color.matches(Regex("#[0-9A-F]{6}")) })
    }
}
