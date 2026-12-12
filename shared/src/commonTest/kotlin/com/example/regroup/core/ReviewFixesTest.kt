package com.example.regroup.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Cases found when the whole app was checked over (December 2026). */
@OptIn(ExperimentalCoroutinesApi::class)
class ReviewFixesTest {
    private val meet = SampleMeets.sundayRun(0)
    private val route = meet.route

    @Test
    fun catchUpNamesTheCarInFrontOfTheBreakNotTheWidestGap() {
        // A at 3000 m, you at 2300 m, C at 500 m: you are cut off by the 700 m gap to A,
        // even though the widest gap (1.8 km) is behind you.
        val cars = listOf(Car("a", "A", 3000.0, 50.0), Car("me", "Me", 2300.0, 50.0), Car("c", "C", 500.0, 50.0))
        val state = ConvoyState(route, cars, 600.0, myCarId = "me")
        assertEquals("You're 700 m behind A. Catch up safely, or tap Regroup to ask them to wait", state.myPrompt)
    }

    @Test
    fun googleMapsGoesToTheMeetingPointWhileGathering() {
        val state = ConvoyState(route, emptyList(), 600.0, phase = ConvoyPhase.GATHERING)
        assertEquals(Handoff.googleMapsDirections(route.points.first(), emptyList()), state.googleMapsUrl)
    }

    @Test
    fun aGpxWithBothATrackAndARouteUsesTheTrack() {
        val gpx = """
            <gpx><rte><rtept lat="1.0" lon="103.0"/><rtept lat="1.5" lon="103.5"/></rte>
            <trk><trkseg><trkpt lat="1.30" lon="103.80"/><trkpt lat="1.31" lon="103.81"/><trkpt lat="1.32" lon="103.82"/></trkseg></trk></gpx>
        """.trimIndent()
        val points = Gpx.parse(gpx)!!.points
        assertEquals(3, points.size)
        assertEquals(LatLng(1.30, 103.80), points.first())
    }

    @Test
    fun aReportWithoutARealPlaceIsIgnored() {
        assertNull(RoadReports.decode("Ben", "🚓 Police reported|POLICE|NaN", 0))
        assertNull(RoadReports.decode("Ben", RoadReports.encode(ReportKind.POLICE, 100.0).replace("100", "Infinity"), 0))
    }

    @Test
    fun directionsSayOneKilometreNotAThousandMetres() {
        assertEquals("1.0 km", TurnByTurnText.distance(990.0))
        assertEquals("950 m", TurnByTurnText.distance(960.0))
    }

    @Test
    fun aCarAtTheStartOfALoopStaysAtTheStart() {
        val start = LatLng(1.30, 103.80)
        val loop = Route(listOf(start, LatLng(1.30, 103.83), LatLng(1.33, 103.83), LatLng(1.33, 103.80), start))
        assertTrue(loop.projectNear(start, 0.0).metersAlong < 10.0)
        // Further round, the car is placed where it really is.
        assertTrue(loop.projectNear(LatLng(1.33, 103.815), 6_000.0).metersAlong in 6_000.0..9_000.0)
    }

    @Test
    fun peopleWhoNeverTurnUpAreLeftOutOnceTheConvoySetsOff() = runTest {
        val backend = InMemoryConvoyBackend()
        val going = meet.going
        assertTrue(going.size >= 2)
        val live = LiveConvoy("c1", meet, backend, backgroundScope, clock = { 0L }, startPhase = ConvoyPhase.GATHERING)
        live.start()
        runCurrent()
        val here = going.first().let { it.userId.ifEmpty { it.driver } }
        backend.publish("c1", PositionUpdate(here, going.first().driver, route.points.first(), 0.0, 0))
        backend.send("c1", ConvoyMessage("Aisha", "Set off", 0, ConvoyMessage.SET_OFF))
        runCurrent()
        assertEquals(listOf(here), live.state.value.cars.map { it.id })
    }

    @Test
    fun anEndThatWasMissedIsFoundByAskingTheBackend() = runTest {
        var now = 0L
        val live = LiveConvoy(
            "c1", meet, InMemoryConvoyBackend(), backgroundScope, clock = { now },
            isEndedInBackend = { true },
        )
        live.start()
        runCurrent()
        now = LiveConvoy.END_CHECK_MS
        live.refresh()
        runCurrent()
        assertTrue(live.state.value.isEnded)
    }

    @Test
    fun anEndThatCantReachTheBackendIsNotBroadcast() = runTest {
        val backend = InMemoryConvoyBackend()
        val heard = mutableListOf<ConvoyMessage>()
        val live = LiveConvoy(
            "c1", meet, backend, backgroundScope, clock = { 0L },
            myCarId = "me", leaderCarId = "me",
            endInBackend = { error("no signal") },
        )
        live.start()
        val listener = backgroundScope.launchCollect(backend) { heard += it }
        runCurrent()
        assertTrue(live.end())
        advanceTimeBy(10_000) // through every retry
        runCurrent()
        assertFalse(live.endedForEveryone)
        assertTrue(heard.none { it.kind == ConvoyMessage.END })
        listener.cancel()
    }

    private fun kotlinx.coroutines.CoroutineScope.launchCollect(backend: ConvoyBackend, onMessage: (ConvoyMessage) -> Unit) =
        launch(kotlinx.coroutines.Dispatchers.Unconfined) { backend.messages("c1").collect { onMessage(it) } }
}
