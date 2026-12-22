package com.mekinial.karte.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/** A car hovering around the gap that counts as split, on the expressway, with positions seconds apart. */
class SplitFlickerTest {
    private val path = (0..400).map { LatLng(1.30 + 0.0010 * it, 103.7) }
    private val meet = Meet("m", "Run", "Aisha", 0L, Place("Start", path.first()), emptyList(), Place("End", path.last()), maxCars = 8, path = path)

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aGapAroundTheLimitDoesNotFlickBetweenTogetherAndSplit() = runTest {
        var now = 1_000_000L
        val backend = InMemoryConvoyBackend()
        fun phone(id: String) = LiveConvoy("c", meet, backend, backgroundScope, { now }, myCarId = id, myName = id, leaderCarId = "a", maxGapSeconds = 90.0)
        val a = phone("a"); val b = phone("b")
        a.start(); b.start(); runCurrent()
        var front = 1500.0
        var changes = 0
        var split = false
        for (t in 0 until 600) {
            now += 1000
            front += 25.0
            val gap = 590 + 25 * sin(t / 40.0)
            if (t % 2 == 0) a.updateMyPosition(meet.route.pointAt(front), 90.0)
            if (t % 2 == 1) b.updateMyPosition(meet.route.pointAt(front - gap), 90.0)
            runCurrent()
            val nowSplit = a.state.value.status is GapStatus.Spread
            if (nowSplit != split) changes++
            split = nowSplit
        }
        assertTrue(changes <= 2, "changed $changes times in ten minutes")
    }
}
