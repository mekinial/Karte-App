package com.mekinial.karte.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DriveNotesTest {
    private val route = Route(listOf(LatLng(1.30, 103.60), LatLng(1.30, 103.90))) // about 33 km
    private fun car(id: String, meters: Double, kmh: Double = 70.0, name: String = id) = Car(id, name, meters, kmh)
    private fun convoy(vararg cars: Car, me: String? = "me") =
        ConvoyState(route, cars.toList(), 600.0, myCarId = me, leaderCarId = cars.first().id)

    @Test
    fun theMostUrgentNoteComesFirst() {
        val s = convoy(car("a", 9000.0, name = "Aisha (leader)"), car("me", 7000.0)).copy(
            suddenStops = listOf(SuddenStop("a", "Aisha (leader)", 9000.0, 5)),
            reports = listOf(RoadReport(ReportKind.POLICE, "Aisha", 7600.0, 1), RoadReport(ReportKind.HAZARD, "Aisha", 9900.0, 1)),
            cameras = listOf(SpeedCamera(route.pointAt(7300.0), 7300.0, 90)),
            calls = listOf(ConvoyCall("d", "Dev", "Need fuel", 9)),
        )
        // The nearest report only; the camera is nearer than it. You're 2 km behind, so you're told to catch up last.
        assertEquals(
            listOf(DriveNoteKind.SUDDEN_STOP, DriveNoteKind.CALL, DriveNoteKind.CAMERA, DriveNoteKind.REPORT, DriveNoteKind.SPLIT),
            s.driveNotes.map { it.kind },
        )
        assertTrue(s.driveNotes.first().urgent)
        assertEquals("Careful. Aisha stopped suddenly, 2 kilometres ahead.", s.driveNotes.first().spoken)
        assertEquals("⛽ Dev: Need fuel", s.driveNotes[1].text)
    }

    @Test
    fun aFarReportWaitsBehindCatchUp() {
        val s = convoy(car("a", 9000.0), car("me", 7000.0)).copy(reports = listOf(RoadReport(ReportKind.POLICE, "A", 9500.0, 1)))
        assertEquals(listOf(DriveNoteKind.SPLIT, DriveNoteKind.REPORT), s.driveNotes.map { it.kind })
        assertEquals("You're 2 kilometres behind a. Catch up safely.", s.driveNotes.first().spoken)
    }

    @Test
    fun nothingIsToldWhileGatheringOrOnceEnded() {
        val s = convoy(car("a", 9000.0), car("me", 7000.0)).copy(cameras = listOf(SpeedCamera(route.pointAt(7300.0), 7300.0, 90)))
        assertTrue(s.copy(phase = ConvoyPhase.GATHERING).driveNotes.isEmpty())
        assertTrue(s.copy(phase = ConvoyPhase.ENDED).driveNotes.isEmpty())
    }

    @Test
    fun eachThingIsAnnouncedOnceWhileItsDistanceCountsDown() {
        val announcer = NoteAnnouncer()
        fun at(meters: Double) = convoy(car("me", meters), me = "me").copy(cameras = listOf(SpeedCamera(route.pointAt(8000.0), 8000.0, 90)))
        assertEquals(1, announcer.fresh(at(7300.0), 0).size)
        assertTrue(announcer.fresh(at(7400.0), 5_000).isEmpty())
        // Still the same one after a long time standing still with nothing new to hear.
        assertTrue(announcer.fresh(at(7500.0), 900_000).isEmpty())
        assertTrue(announcer.fresh(at(8100.0), 940_000).isEmpty())
    }

    @Test
    fun aGapRightAtTheLimitIsNotAnnouncedOverAndOver() {
        val announcer = NoteAnnouncer()
        val split = convoy(car("a", 7700.0), car("me", 7000.0))
        val together = convoy(car("a", 7500.0), car("me", 7000.0))
        assertEquals(listOf("split-me"), announcer.fresh(split, 0).map { it.key })
        assertTrue(announcer.fresh(together, 10_000).isEmpty())
        assertTrue(announcer.fresh(split, 20_000).isEmpty())
        assertTrue(announcer.fresh(together, 30_000).isEmpty())
        // Together for over a minute, then split again: that's news.
        assertEquals(1, announcer.fresh(split, 100_000).size)
    }

    @Test
    fun yourPlaceInTheConvoy() {
        val s = convoy(car("a", 7800.0, name = "Aisha (leader)"), car("me", 7500.0), car("d", 7480.0, name = "Dev"), car("e", 7100.0))
        assertEquals("2nd of 4 · Aisha 300 m ahead · Dev just behind", s.orderLine)
        assertEquals(s.orderLine, s.statusDetail)
        // A car out of signal isn't placed; a watcher has no place.
        assertEquals("2nd of 3 · Aisha 300 m ahead · e 400 m behind", s.copy(signalLostIds = setOf("d")).orderLine)
        assertNull(s.copy(myCarId = null).orderLine)
        assertEquals("4 cars, no big gaps", s.copy(myCarId = null).statusDetail)
        assertEquals("1st of 2 · Dev 1.2 km behind", convoy(car("me", 9200.0), car("d", 8000.0, name = "Dev")).orderLine)
        assertNull(convoy(car("me", 9200.0)).orderLine)
    }

    @Test
    fun theSplitLineTalksToYou() {
        assertEquals("You're 2.0 km (about 2 min) behind a", convoy(car("a", 9000.0), car("me", 7000.0)).statusDetail)
        assertEquals("d is 2.0 km (about 2 min) behind you", convoy(car("me", 9000.0), car("d", 7000.0)).statusDetail)
    }

    @Test
    fun ordinalsAndSpokenDistances() {
        assertEquals(listOf("1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "22nd"), listOf(1, 2, 3, 4, 11, 12, 13, 21, 22).map(::ordinal))
        assertEquals("800 metres", DriveNotes.spokenDistance(812.0))
        assertEquals("1 kilometre", DriveNotes.spokenDistance(990.0))
        assertEquals("1.2 kilometres", DriveNotes.spokenDistance(1210.0))
        assertEquals("3 kilometres", DriveNotes.spokenDistance(2990.0))
    }

    @Test
    fun missingCarsAreNamedWhenSettingOff() {
        assertNull(settingOffWithout(emptyList()))
        assertEquals("Setting off without Dev", settingOffWithout(listOf("Dev")))
        assertEquals("Setting off without Dev and Mo", settingOffWithout(listOf("Dev", "Mo")))
        assertEquals("Setting off without Dev and 2 others", settingOffWithout(listOf("Dev", "Mo", "Al")))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aCallFromAnotherDriverShowsForAMomentOnly() = runTest {
        var now = 1_000_000L
        val backend = InMemoryConvoyBackend()
        val meet = Meet("m", "Run", "Aisha", 0L, Place("Start", route.points.first()), emptyList(), Place("End", route.points.last()), maxCars = 8, path = route.points)
        val me = LiveConvoy("c", meet, backend, backgroundScope, { now }, myCarId = "me", myName = "Kai")
        val dev = LiveConvoy("c", meet, backend, backgroundScope, { now }, myCarId = "dev", myName = "Dev")
        me.start(); dev.start(); runCurrent()
        dev.sendQuickCall("Need fuel")
        me.sendQuickCall("Pulled over")
        runCurrent()
        // Yours isn't shown back to you.
        assertEquals(listOf("⛽ Dev: Need fuel"), me.state.value.calls.map { it.line })
        assertEquals(listOf("🅿️ Kai: Pulled over"), dev.state.value.calls.map { it.line })
        now += ConvoyCall.SHOW_MS
        me.refresh(); runCurrent()
        assertTrue(me.state.value.calls.isEmpty())
        // Sent 15 minutes ago, with no signal until now: in the list, but not announced as if it just happened.
        backend.send("c", ConvoyMessage("Dev", "Need a stop", now - 15 * 60_000L, carId = "dev"))
        runCurrent()
        assertTrue(me.state.value.calls.isEmpty())
        assertTrue("Dev: Need a stop" in me.state.value.messages)
        assertTrue(me.state.value.messages.contains("Dev: Need fuel"), "it stays in the list")
        // A phone whose clock is 15 minutes slow, as its positions show: its call is news.
        dev.stop()
        backend.publish("c", PositionUpdate("dev", "Dev", route.points.first(), 0.0, now - 15 * 60_000L))
        runCurrent()
        now += 2_000
        backend.send("c", ConvoyMessage("Dev", "Running late", now - 15 * 60_000L, carId = "dev"))
        runCurrent()
        assertEquals(listOf("⏱️ Dev: Running late"), me.state.value.calls.map { it.line })
        me.end(); advanceUntilIdle()
        assertFalse(me.state.value.messages.contains("Dev: Need fuel"), "old news once the drive is over")
    }
}

class HeldBackNotesTest {
    private fun note(key: String, kind: DriveNoteKind = DriveNoteKind.SPLIT) = DriveNote(kind, key, key, key)

    @Test
    fun aNoteThatComesBackAndStaysIsAnnouncedOnceTheQuietIsOver() {
        val announcer = NoteAnnouncer()
        val split = listOf(note("split-me"))
        assertEquals(1, announcer.fresh(split, 0).size)
        assertTrue(announcer.fresh(emptyList(), 30_000).isEmpty())
        assertTrue(announcer.fresh(split, 50_000).isEmpty(), "back too soon")
        assertTrue(announcer.fresh(split, 80_000).isEmpty(), "still too soon")
        assertEquals(1, announcer.fresh(split, 95_000).size, "still split a minute later: worth saying")
        assertTrue(announcer.fresh(split, 300_000).isEmpty(), "but only once")
    }

    @Test
    fun aSlowCarThatBreaksDownLaterIsAnnouncedAgain() {
        val announcer = NoteAnnouncer()
        val ben = listOf(note("slow-ben", DriveNoteKind.SLOW_CAR))
        assertEquals(1, announcer.fresh(ben, 0).size)
        announcer.fresh(emptyList(), 60_000)
        assertTrue(announcer.fresh(ben, 180_000).isEmpty())
        assertEquals(1, announcer.fresh(ben, 245_000).size)
    }
}

class WhereYouStandTest {
    private val route = Route(listOf(LatLng(1.30, 103.60), LatLng(1.30, 103.90)))
    private val driving = ConvoyState(route, listOf(Car("me", "Kai", 500.0, 60.0)), 600.0, myCarId = "me")
    private fun note(s: ConvoyState, denied: Boolean = false, waiting: Boolean = false, live: Boolean = true) = WhereYouStand.note(s, denied, waiting, live)

    @Test
    fun nothingIsSaidWhenYourRealPositionShows() = assertNull(note(driving.copy(myPositionFromGps = true)))

    @Test
    fun aRealConvoyNeverSaysYourCarDrivesItself() {
        assertEquals("Waiting for GPS…", note(driving, waiting = true))
        assertEquals("Location is off, so the others can't see where you are.", note(driving, denied = true))
        assertEquals("Practice drive: your car drives itself.", note(driving, live = false))
    }

    @Test
    fun watchersAreToldHowToJoin() {
        assertTrue(note(driving.copy(myCarId = null))!!.startsWith("You're watching this convoy."))
        assertEquals("Convoy ended.", note(driving.copy(phase = ConvoyPhase.ENDED)))
    }
}
