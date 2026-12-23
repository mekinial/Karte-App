package com.mekinial.karte.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The backup map's names on small car screens. */
class RadarSpreadTest {
    @Test
    fun `cars far enough apart stay where they are`() {
        assertEquals(listOf(60f, 160f, 300f), spread(listOf(60f, 160f, 300f), 420f, 44f))
    }

    @Test
    fun `cars close together get room for their names`() {
        assertEquals(listOf(60f, 104f, 148f, 300f), spread(listOf(60f, 70f, 80f, 300f), 420f, 44f))
    }

    @Test
    fun `cars bunched at the back move up instead of off the screen`() {
        assertEquals(listOf(60f, 376f, 420f), spread(listOf(60f, 410f, 420f), 420f, 44f))
    }

    @Test
    fun `a long convoy stays on the screen and in order`() {
        val out = spread(List(20) { 60f + it }, 420f, 44f)
        assertEquals(60f, out.first(), 0.01f)
        assertEquals(420f, out.last(), 0.01f)
        assertTrue(out.zipWithNext().all { (a, b) -> b > a })
    }

    @Test
    fun `one car or none is left alone`() {
        assertEquals(listOf(60f), spread(listOf(60f), 420f, 44f))
        assertEquals(emptyList<Float>(), spread(emptyList(), 420f, 44f))
    }
}
