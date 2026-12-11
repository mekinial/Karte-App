package com.example.regroup.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LiveConvoyTest {
    private val meet = SampleMeets.sundayRun(0)
    private val path = SampleMeets.sundayRunPath

    @Test
    fun phonesInTheSameConvoySeeEachOtherAndTheGap() = runTest {
        val backend = InMemoryConvoyBackend()
        val live = LiveConvoy("c1", meet, backend, backgroundScope, clock = { 0L })
        live.start()
        runCurrent()

        backend.publish("c1", PositionUpdate("a", "Aisha", path[1], 60.0, 0))
        backend.publish("c1", PositionUpdate("b", "Ben", path[0], 60.0, 0))
        backend.publish("other", PositionUpdate("x", "Stranger", path[0], 60.0, 0)) // a different convoy
        runCurrent()

        val state = live.state.value
        assertEquals(setOf("a", "b"), state.cars.map { it.id }.toSet())
        assertFalse(state.isTogether) // the first leg is about 2.5 km, well over the 600 m limit
        assertEquals(setOf("b"), state.cutOffIds)
    }

    @Test
    fun aQuietPhoneIsMarkedLostSignalInsteadOfCutOff() = runTest {
        var now = 0L
        val backend = InMemoryConvoyBackend()
        val live = LiveConvoy("c1", meet, backend, backgroundScope, clock = { now })
        live.start()
        runCurrent()

        backend.publish("c1", PositionUpdate("a", "Aisha", path[1], 60.0, 0))
        backend.publish("c1", PositionUpdate("b", "Ben", path[0], 60.0, 0))
        runCurrent()

        now = 60_000 // Ben's phone goes into a tunnel; Aisha keeps sending
        backend.publish("c1", PositionUpdate("a", "Aisha", path[1], 60.0, now))
        runCurrent()

        val state = live.state.value
        assertEquals(setOf("b"), state.signalLostIds)
        assertTrue(state.isTogether)
        assertEquals("1 car(s) lost signal", state.statusDetail)
    }

    @Test
    fun messagesReachTheConvoy() = runTest {
        val backend = InMemoryConvoyBackend()
        val live = LiveConvoy("c1", meet, backend, backgroundScope, clock = { 0L })
        live.start()
        runCurrent()
        backend.send("c1", ConvoyMessage("Ben", "Need fuel", 0))
        runCurrent()
        assertEquals(listOf("Ben: Need fuel"), live.state.value.messages)
    }
}
