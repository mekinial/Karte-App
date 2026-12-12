package com.example.regroup.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoadReportsTest {
    private val route = Route(SampleMeets.sundayRunPath)

    private fun state(me: Double, vararg reports: RoadReport) = ConvoyState(
        route, listOf(Car("a", "Aisha", me + 2000, 60.0), Car("me", "You", me, 60.0)), 600.0,
        myCarId = "me", reports = reports.toList(),
    )

    @Test
    fun aMessageRoundTrips() {
        val text = RoadReports.encode(ReportKind.POLICE, 1234.6)
        assertEquals("🚓 Police reported", RoadReports.note(text))
        assertEquals(RoadReport(ReportKind.POLICE, "Aisha", 1234.0, 5L), RoadReports.decode("Aisha", text, 5L))
        assertNull(RoadReports.decode("Aisha", "Need fuel", 5L))
        assertNull(RoadReports.decode("Aisha", "x|NOT_A_KIND|5", 5L))
    }

    @Test
    fun warnsAboutTheNearestReportAhead() {
        val far = RoadReport(ReportKind.ROADWORKS, "Aisha", 3500.0, 0L)
        val near = RoadReport(ReportKind.POLICE, "Aisha", 1820.0, 0L)
        val behind = RoadReport(ReportKind.HAZARD, "Ben", 500.0, 0L)
        val ahead = state(1000.0, far, near, behind).reportAhead!!
        assertEquals(ReportKind.POLICE, ahead.report.kind)
        assertEquals("🚓 Police 800 m ahead, reported by Aisha", ahead.text)
        assertNull(state(1000.0, behind).reportAhead)
        assertNull(state(1000.0, RoadReport(ReportKind.HAZARD, "A", 9000.0, 0L)).reportAhead) // too far to matter yet
    }

    @Test
    fun theSameThingReportedTwiceIsOnePin() {
        val first = RoadReport(ReportKind.POLICE, "Aisha", 1000.0, 0L)
        val again = RoadReport(ReportKind.POLICE, "Ben", 1100.0, 10L)
        val other = RoadReport(ReportKind.HAZARD, "Ben", 1100.0, 10L)
        assertEquals(listOf(again), RoadReports.add(listOf(first), again))
        assertEquals(2, RoadReports.add(listOf(first), other).size)
    }

    @Test
    fun oldOrPassedReportsFadeOut() {
        val r = RoadReport(ReportKind.HAZARD, "A", 1000.0, 0L)
        assertEquals(listOf(r), RoadReports.prune(listOf(r), 60_000L, lastCarMeters = 900.0))
        assertTrue(RoadReports.prune(listOf(r), RoadReports.LIFETIME_MS, 900.0).isEmpty())
        assertTrue(RoadReports.prune(listOf(r), 60_000L, lastCarMeters = 1400.0).isEmpty())
    }

    @Test
    fun aLiveReportReachesTheOtherCars() = kotlinx.coroutines.test.runTest {
        val backend = InMemoryConvoyBackend()
        val meet = SampleMeets.sundayRun(0)
        val route = meet.route
        val a = LiveConvoy("c1", meet, backend, backgroundScope, clock = { 1000L }, myCarId = "a", myName = "Aisha")
        val b = LiveConvoy("c1", meet, backend, backgroundScope, clock = { 1000L }, myCarId = "b", myName = "Ben")
        a.start(); b.start()
        testScheduler.runCurrent()
        a.updateMyPosition(route.pointAt(1500.0))
        testScheduler.runCurrent()
        a.report(ReportKind.POLICE)
        testScheduler.runCurrent()
        val got = b.state.value.reports.single()
        assertEquals(ReportKind.POLICE, got.kind)
        assertEquals("Aisha", got.from)
        assertTrue(kotlin.math.abs(got.metersAlongRoute - 1500.0) < 30)
        assertEquals("Aisha: 🚓 Police reported", b.state.value.messages.first())
    }

    @Test
    fun aReportRightAheadDoesNotSayZeroMetres() {
        val r = RoadReport(ReportKind.HAZARD, "Aisha", 100.0, 0)
        assertEquals("⚠️ Hazard just ahead, reported by Aisha", ReportAhead(r, 40.0).text)
        assertEquals("⚠️ Hazard 50 m ahead, reported by Aisha", ReportAhead(r, 60.0).text)
    }
}
