package com.example.regroup.core

import io.github.jan.supabase.realtime.RealtimeChannel.Status
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** The watchdog that turns a silent, refused or lost live-updates channel into an error the retry loops see. */
class ChannelWatchTest {
    @Test
    fun aJoinThatNeverHappensFails() = runTest {
        val status = MutableStateFlow(Status.SUBSCRIBING)
        val watch = async { runCatching { watchJoined(status, 30.seconds) }.exceptionOrNull() }
        advanceTimeBy(29.seconds)
        runCurrent()
        assertFalse(watch.isCompleted, "still waiting before the limit")
        // supabase-kt gives up on a refused join by going UNSUBSCRIBED, without throwing.
        status.value = Status.UNSUBSCRIBED
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals("Live updates couldn't start", watch.await()?.message, "the whole gap counts, not just the last state: 29 s + 2 s")
    }

    @Test
    fun aNormalReconnectIsLetThrough() = runTest {
        val status = MutableStateFlow(Status.SUBSCRIBING)
        var joins = 0
        val watch = async { runCatching { watchJoined(status, 30.seconds) { joins++ } }.exceptionOrNull() }
        runCurrent()
        status.value = Status.SUBSCRIBED
        runCurrent()
        // The socket drops: every channel is marked UNSUBSCRIBED, then rejoined about 7 s later.
        status.value = Status.UNSUBSCRIBED
        advanceTimeBy(7.seconds)
        status.value = Status.SUBSCRIBING
        advanceTimeBy(1.seconds)
        status.value = Status.SUBSCRIBED
        advanceTimeBy(120.seconds)
        runCurrent()
        assertFalse(watch.isCompleted, "a short gap doesn't stop live updates")
        assertEquals(1, joins, "onJoined is called once")
        watch.cancel()
    }

    @Test
    fun aChannelThatDropsAndDoesntComeBackFails() = runTest {
        val status = MutableStateFlow(Status.SUBSCRIBED)
        val watch = async { runCatching { watchJoined(status, 30.seconds) }.exceptionOrNull() }
        runCurrent()
        status.value = Status.UNSUBSCRIBED
        advanceTimeBy(31.seconds)
        runCurrent()
        assertTrue(watch.isCompleted)
        assertEquals("Live updates stopped", watch.await()?.message)
    }
}
