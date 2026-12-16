package com.mekinial.karte.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The map zooming with the convoy's speed, and cars that have lost signal. */
class SpeedAndSignalMapTest {
    private val route = Route(SampleMeets.sundayRunPath)

    private fun state(speed: Double, vararg lost: String) = ConvoyState(
        route,
        listOf(Car("a", "Aisha", 1200.0, speed), Car("b", "Ben", 1150.0, speed), Car("me", "Me", 1100.0, speed)),
        600.0,
        phase = ConvoyPhase.DRIVING,
        myCarId = "me",
        signalLostIds = lost.toSet(),
    )

    /** The camera after the convoy has kept one speed for a while (it eases in over a few seconds). */
    private fun settled(speed: Double): MapMotion.Camera {
        val motion = MapMotion()
        val s = state(speed)
        var camera: MapMotion.Camera? = null
        for (t in 0..600) camera = motion.frame(s, t * 50L).camera
        return camera!!
    }

    @Test
    fun theMapIsFurtherOutAndMoreTiltedOnTheExpressway() {
        val town = settled(30.0)
        val road = settled(100.0)
        assertTrue(road.zoom < town.zoom - 0.8, "zoom ${road.zoom} vs ${town.zoom}")
        assertTrue(road.pitch > town.pitch, "pitch ${road.pitch} vs ${town.pitch}")
    }

    @Test
    fun speedFactorRunsFromTownToExpressway() {
        assertEquals(0.0, MapMotion.speedFactor(20.0))
        assertEquals(0.5, MapMotion.speedFactor(65.0))
        assertEquals(1.0, MapMotion.speedFactor(120.0))
    }

    @Test
    fun aBriefSpeedBurstDoesNotPumpTheZoom() {
        val motion = MapMotion()
        var camera: MapMotion.Camera? = null
        for (t in 0..400) camera = motion.frame(state(30.0), t * 50L).camera
        val before = camera!!.zoom
        // One second at expressway speed, then back to town speed.
        val fast = state(100.0)
        for (t in 401..420) camera = motion.frame(fast, t * 50L).camera
        assertTrue(before - camera!!.zoom < 0.3, "moved ${before - camera.zoom}")
    }

    @Test
    fun aCarWithoutSignalIsFadedAndSaysWhenItWasLastSeen() {
        val s = state(60.0, "b").copy(lastSeenMinutes = mapOf("b" to 3))
        assertTrue(s.isFaded("b"))
        assertFalse(s.isFaded("a"))
        assertEquals("Ben · seen 3 min ago", s.mapLabels["b"])
        assertEquals("Ben · no signal", s.copy(lastSeenMinutes = emptyMap()).mapLabels["b"])
    }

    @Test
    fun yourOwnCarIsNeverFaded() {
        assertFalse(state(60.0, "me").isFaded("me"))
    }
}
