package com.example.regroup.core

import io.github.jan.supabase.realtime.RealtimeChannel.Status
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Keeping a channel joined: supabase-kt 3.6 (with maxAttempts = 1) leaves a refused or dropped
 * channel UNSUBSCRIBED without a word, so [keepJoined] joins it again, backing off while refused.
 */
class ChannelWatchTest {
    @Test
    fun aRefusedJoinIsTriedAgainLessAndLessOften() = runTest {
        val status = MutableStateFlow(Status.SUBSCRIBING)
        val rejoins = mutableListOf<Long>()
        val keeping = launch {
            keepJoined(status, 30.seconds, 10.minutes) {
                rejoins += currentTime / 1000
                // The library sends the join again, and the server refuses it again.
                status.value = Status.SUBSCRIBING
                status.value = Status.UNSUBSCRIBED
            }
        }
        runCurrent()
        status.value = Status.UNSUBSCRIBED // refused: no error is thrown, the status just changes
        advanceTimeBy(30.minutes.inWholeMilliseconds + 1)
        // 30 s, then 1, 2, 4, 8 minutes later, then every 10 minutes.
        assertEquals(listOf<Long>(30, 90, 210, 450, 930, 1530), rejoins.take(6))
        keeping.cancel()
    }

    @Test
    fun aNormalReconnectIsLeftToTheLibrary() = runTest {
        val status = MutableStateFlow(Status.SUBSCRIBING)
        var rejoins = 0
        var joins = 0
        val keeping = launch { keepJoined(status, 30.seconds, 10.minutes, onJoined = { joins++ }) { rejoins++ } }
        runCurrent()
        status.value = Status.SUBSCRIBED
        runCurrent()
        // The socket drops: every channel is marked UNSUBSCRIBED, then rejoined about 7 s later.
        status.value = Status.UNSUBSCRIBED
        advanceTimeBy(7_000)
        status.value = Status.SUBSCRIBING
        advanceTimeBy(1_000)
        status.value = Status.SUBSCRIBED
        advanceTimeBy(10.minutes.inWholeMilliseconds)
        runCurrent()
        assertEquals(0, rejoins, "a short gap needs nothing from us")
        assertEquals(2, joins)
        keeping.cancel()
    }

    @Test
    fun aJoinStartsTheWaitsAgain() = runTest {
        val status = MutableStateFlow(Status.SUBSCRIBED)
        val rejoins = mutableListOf<Long>()
        val keeping = launch { keepJoined(status, 30.seconds, 10.minutes) { rejoins += currentTime / 1000 } }
        runCurrent()
        status.value = Status.UNSUBSCRIBED // dropped mid-drive
        advanceTimeBy(91_000) // joined again at 30 s, tried again at 90 s
        status.value = Status.SUBSCRIBED // back
        runCurrent()
        status.value = Status.UNSUBSCRIBED // dropped again: 30 s, not 2 minutes
        advanceTimeBy(31_000)
        assertEquals(listOf<Long>(30, 90, 121), rejoins)
        keeping.cancel()
    }
}
