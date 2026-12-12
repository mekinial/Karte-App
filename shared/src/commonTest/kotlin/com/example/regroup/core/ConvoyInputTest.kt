package com.example.regroup.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import kotlin.time.TimeSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a convoy does with things on its channel that a misbehaving phone could send. */
@OptIn(ExperimentalCoroutinesApi::class)
class ConvoyInputTest {
    // A meet from the backend: answers carry account ids, so the convoy checks who is in it.
    private val meet = SampleMeets.sundayRun(0).copy(
        organiserId = "u-aisha",
        rsvps = listOf(
            Rsvp("Aisha", "Civic", RsvpStatus.GOING, "u-aisha"),
            Rsvp("Ben", "GR86", RsvpStatus.GOING, "u-ben"),
            Rsvp("Mo", "Golf", RsvpStatus.MAYBE, "u-mo"),
        ),
    )
    private val route = meet.route
    private fun along(m: Double) = route.pointAt(m)

    private fun convoy(
        backend: ConvoyBackend,
        scope: kotlinx.coroutines.CoroutineScope,
        latestGoing: (suspend () -> List<Rsvp>)? = null,
        timeSource: TimeSource = TimeSource.Monotonic,
        startPhase: ConvoyPhase = ConvoyPhase.DRIVING,
        isEndedInBackend: (suspend () -> Boolean)? = null,
    ) = LiveConvoy(
        "c1", meet, backend, scope, clock = { 1_000L }, myCarId = "u-ben", myName = "Ben",
        leaderCarId = "u-aisha", startPhase = startPhase, isEndedInBackend = isEndedInBackend,
        latestGoing = latestGoing, timeSource = timeSource,
    )

    @Test
    fun positionsFromCarsNotGoingAreDropped() = runTest {
        val backend = InMemoryConvoyBackend()
        val live = convoy(backend, backgroundScope)
        live.start()
        runCurrent()
        backend.publish("c1", PositionUpdate("u-aisha", "Aisha", along(500.0), 50.0, 1_000))
        backend.publish("c1", PositionUpdate("u-mo", "Mo", along(400.0), 50.0, 1_000)) // only Maybe
        backend.publish("c1", PositionUpdate("u-stranger", "Stranger", along(300.0), 50.0, 1_000))
        runCurrent()
        assertEquals(listOf("u-aisha"), live.state.value.cars.map { it.id })
    }

    @Test
    fun aCarIsShownUnderItsNameInTheMeetNotTheNameItClaims() = runTest {
        val backend = InMemoryConvoyBackend()
        val live = convoy(backend, backgroundScope)
        live.start()
        runCurrent()
        backend.publish("c1", PositionUpdate("u-aisha", "Organiser (official)", along(500.0), 50.0, 1_000))
        backend.send("c1", ConvoyMessage("Organiser", "Turn back", 1_000, ConvoyMessage.CHAT, carId = "u-aisha"))
        runCurrent()
        assertEquals("Aisha", live.state.value.cars.single().driver)
        assertEquals(listOf("Aisha: Turn back"), live.state.value.messages)
    }

    @Test
    fun messagesWithoutAKnownCarAreDropped() = runTest {
        val backend = InMemoryConvoyBackend()
        val live = convoy(backend, backgroundScope)
        live.start()
        runCurrent()
        backend.send("c1", ConvoyMessage("Aisha", "No car id", 1_000))
        backend.send("c1", ConvoyMessage("Aisha", "Not going", 1_000, carId = "u-mo"))
        backend.send("c1", ConvoyMessage("Aisha", "Odd kind", 1_000, kind = "admin", carId = "u-aisha"))
        runCurrent()
        assertTrue(live.state.value.messages.isEmpty())
    }

    @Test
    fun anEndFromACarThatIsNotTheOrganisersIsIgnored() = runTest {
        val backend = InMemoryConvoyBackend()
        // Even with a backend that would say yes, the End is dropped before it is asked.
        val live = LiveConvoy(
            "c1", meet, backend, backgroundScope, clock = { 1_000L }, myCarId = "u-aisha", myName = "Aisha",
            leaderCarId = "u-aisha", isEndedInBackend = { true },
        )
        live.start()
        runCurrent()
        backend.send("c1", ConvoyMessage("Aisha", "Ended the convoy", 1_000, ConvoyMessage.END, carId = "u-ben"))
        runCurrent()
        assertFalse(live.state.value.isEnded)
    }

    @Test
    fun nobodyElseCanMoveYourCarOnYourScreen() = runTest {
        val backend = InMemoryConvoyBackend()
        val live = convoy(backend, backgroundScope)
        live.start()
        runCurrent()
        assertTrue(live.updateMyPosition(along(1_000.0)))
        backend.publish("c1", PositionUpdate("u-ben", "Ben", along(5_000.0), 50.0, 1_000))
        runCurrent()
        val mine = live.state.value.cars.single { it.id == "u-ben" }.metersAlongRoute
        assertTrue(mine < 1_500.0, "your car stays where your GPS put it, not at $mine")
    }

    @Test
    fun longTextsAreCutWhenSentAndWhenReceived() = runTest {
        val backend = InMemoryConvoyBackend()
        val sent = mutableListOf<ConvoyMessage>()
        val live = convoy(backend, backgroundScope)
        live.start()
        val listener = backgroundScope.launch(kotlinx.coroutines.Dispatchers.Unconfined) { backend.messages("c1").collect { sent += it } }
        runCurrent()
        live.sendQuickCall("x".repeat(5_000))
        runCurrent()
        assertEquals(ConvoyInput.MAX_TEXT, sent.single().text.length)
        assertEquals("u-ben", sent.single().carId)

        // A phone that skips the check on sending is still cut short on arrival.
        backend.send("c1", ConvoyMessage("Aisha", "y".repeat(5_000), 1_000, carId = "u-aisha"))
        runCurrent()
        assertEquals("Aisha: " + "y".repeat(ConvoyInput.MAX_TEXT), live.state.value.messages.first())
        listener.cancel()
    }

    @Test
    fun numbersAreKeptInRangeAndNonsenseIsDropped() {
        val now = 1_000_000L
        assertNull(ConvoyInput.position(PositionUpdate("a", "A", LatLng(91.0, 0.0), 0.0, now), now))
        assertNull(ConvoyInput.position(PositionUpdate("a", "A", LatLng(0.0, -181.0), 0.0, now), now))
        assertNull(ConvoyInput.position(PositionUpdate("a", "A", LatLng(Double.NaN, 0.0), 0.0, now), now))
        assertNull(ConvoyInput.position(PositionUpdate("", "A", LatLng(1.0, 103.0), 0.0, now), now))
        assertNull(ConvoyInput.position(PositionUpdate("a".repeat(500), "A", LatLng(1.0, 103.0), 0.0, now), now))

        val fast = ConvoyInput.position(PositionUpdate("a", "A", LatLng(1.0, 103.0), 9e9, now), now)!!
        assertEquals(ConvoyInput.MAX_SPEED_KMH, fast.speedKmh)
        assertEquals(0.0, ConvoyInput.position(PositionUpdate("a", "A", LatLng(1.0, 103.0), -5.0, now), now)!!.speedKmh)
        assertEquals(0.0, ConvoyInput.position(PositionUpdate("a", "A", LatLng(1.0, 103.0), Double.POSITIVE_INFINITY, now), now)!!.speedKmh)
        // A time far in the future (to look "heard from" for ever) is replaced by now.
        assertEquals(now, ConvoyInput.position(PositionUpdate("a", "A", LatLng(1.0, 103.0), 50.0, Long.MAX_VALUE), now)!!.atEpochMs)
        assertEquals(ConvoyInput.MAX_NAME, ConvoyInput.position(PositionUpdate("a", "n".repeat(999), LatLng(1.0, 103.0), 50.0, now), now)!!.driver.length)

        assertNull(ConvoyInput.message(ConvoyMessage("A", "hi", now, kind = "drop_tables"), now))
        assertEquals(ConvoyInput.MAX_TEXT, ConvoyInput.message(ConvoyMessage("A", "z".repeat(999), now), now)!!.text.length)
    }

    @Test
    fun badInputDoesNotStopTheConvoyHearingGoodInput() = runTest {
        val backend = InMemoryConvoyBackend()
        val live = convoy(backend, backgroundScope)
        live.start()
        runCurrent()
        backend.publish("c1", PositionUpdate("u-aisha", "Aisha", LatLng(Double.NaN, Double.POSITIVE_INFINITY), Double.NaN, -1))
        backend.publish("c1", PositionUpdate("u-aisha", "Aisha", LatLng(1e300, -1e300), 1e300, Long.MIN_VALUE))
        runCurrent()
        assertTrue(live.state.value.cars.isEmpty())
        backend.publish("c1", PositionUpdate("u-aisha", "Aisha", along(500.0), 50.0, 1_000))
        runCurrent()
        assertEquals(listOf("u-aisha"), live.state.value.cars.map { it.id })
    }

    @Test
    fun someoneWhoSaidGoingAfterTheStartIsLetIn() = runTest {
        val backend = InMemoryConvoyBackend()
        var asked = 0
        var going = meet.going + Rsvp("Mo", "Golf", RsvpStatus.GOING, "u-mo")
        val live = convoy(backend, backgroundScope, timeSource = testTimeSource, latestGoing = {
            asked++
            going
        })
        live.start()
        runCurrent()
        backend.publish("c1", PositionUpdate("u-mo", "Mo", along(400.0), 50.0, 1_000))
        runCurrent() // the first is dropped while the convoy asks who's going now
        backend.publish("c1", PositionUpdate("u-mo", "Mo", along(420.0), 50.0, 1_000))
        going = going + Rsvp("Zed", "Mini", RsvpStatus.GOING, "u-zed") // says Going just after
        backend.publish("c1", PositionUpdate("u-zed", "Zed", along(420.0), 50.0, 1_000))
        runCurrent()
        assertEquals(listOf("u-mo"), live.state.value.cars.map { it.id })
        assertEquals(1, asked, "unknown cars ask the backend at most every ${LiveConvoy.ROSTER_ASK_MS} ms")

        // The second unknown car isn't forgotten: one ask is made once the 30 s are up.
        advanceTimeBy(LiveConvoy.ROSTER_ASK_MS + 1)
        runCurrent()
        assertEquals(2, asked)
        backend.publish("c1", PositionUpdate("u-zed", "Zed", along(430.0), 50.0, 1_000))
        runCurrent()
        assertEquals(setOf("u-mo", "u-zed"), live.state.value.cars.map { it.id }.toSet())
    }

    @Test
    fun aLateJoinersMessageIsShownOnceTheGoingListIsIn() = runTest {
        val backend = InMemoryConvoyBackend()
        val live = convoy(backend, backgroundScope, timeSource = testTimeSource, latestGoing = {
            meet.going + Rsvp("Mo", "Golf", RsvpStatus.GOING, "u-mo")
        })
        live.start()
        runCurrent()
        backend.send("c1", ConvoyMessage("Mo", "Running 5 min late", 1_000, carId = "u-mo"))
        backend.send("c1", ConvoyMessage("X", "Spam", 1_000, carId = "u-stranger"))
        runCurrent()
        assertEquals(listOf("Mo: Running 5 min late"), live.state.value.messages)
    }

    @Test
    fun theOrganisersRealEndEndsTheConvoy() = runTest {
        val backend = InMemoryConvoyBackend()
        val live = convoy(backend, backgroundScope, isEndedInBackend = { true })
        live.start()
        runCurrent()
        backend.send("c1", ConvoyMessage("Aisha", "Ended the convoy", 1_000, ConvoyMessage.END, carId = "u-aisha"))
        runCurrent()
        assertTrue(live.state.value.isEnded)
    }

    @Test
    fun everyoneGoingCheckingInSetsOff() = runTest {
        val backend = InMemoryConvoyBackend()
        val live = convoy(backend, backgroundScope, startPhase = ConvoyPhase.GATHERING)
        live.start()
        runCurrent()
        assertEquals(setOf("u-aisha", "u-ben"), live.state.value.cars.map { it.id }.toSet())
        assertTrue(live.updateMyPosition(meet.meetingPoint.location))
        backend.publish("c1", PositionUpdate("u-aisha", "Aisha", meet.meetingPoint.location, 0.0, 1_000))
        runCurrent()
        assertEquals(ConvoyPhase.DRIVING, live.state.value.phase)
        assertEquals(setOf("u-aisha", "u-ben"), live.state.value.checkedInIds)
    }

    @Test
    fun yourOwnChatComesBackUnderYourName() = runTest {
        val backend = InMemoryConvoyBackend()
        val live = convoy(backend, backgroundScope)
        live.start()
        runCurrent()
        live.sendQuickCall("Pulled over")
        runCurrent()
        assertEquals(listOf("Ben: Pulled over"), live.state.value.messages)
    }

    @Test
    fun practiceMeetsWithoutAccountsAreNotChecked() = runTest {
        val backend = InMemoryConvoyBackend()
        val live = LiveConvoy("c1", SampleMeets.sundayRun(0), backend, backgroundScope, clock = { 0L })
        live.start()
        runCurrent()
        backend.publish("c1", PositionUpdate("anyone", "Anyone", along(100.0), 50.0, 0))
        runCurrent()
        assertEquals(listOf("anyone"), live.state.value.cars.map { it.id })
    }
}
