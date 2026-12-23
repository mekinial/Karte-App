package com.mekinial.karte.car

import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.navigation.NavigationManager
import androidx.car.app.navigation.NavigationManagerCallback
import androidx.car.app.navigation.model.Destination
import androidx.car.app.navigation.model.Trip
import com.mekinial.karte.TurnByTurn
import kotlinx.coroutines.flow.StateFlow

/**
 * Tells the car when Karte is navigating: its own display (behind the wheel) then shows the next turn,
 * and when Waze or Google Maps starts navigating, Karte's directions stop.
 */
internal class CarNavigation(
    private val context: CarContext,
    private val directions: StateFlow<TurnByTurn.Guidance> = TurnByTurn.guidance,
    private val stop: () -> Unit = TurnByTurn::stop,
) {
    private val manager = context.getCarService(NavigationManager::class.java)
    private var navigating = false

    /** Runs until it's cancelled. */
    suspend fun run() {
        manager.setNavigationManagerCallback(object : NavigationManagerCallback {
            override fun onStopNavigation() {
                navigating = false // the car has ended it already
                stop()
            }
        })
        directions.collect(::show)
    }

    fun close() {
        end()
        runCatching { manager.clearNavigationManagerCallback() }
    }

    private fun show(guide: TurnByTurn.Guidance) {
        if (!guide.needsLocation) return end()
        try {
            if (!navigating) {
                manager.navigationStarted()
                navigating = true
            }
            manager.updateTrip(trip(guide))
        } catch (e: RuntimeException) {
            // The car went away meanwhile, or doesn't take trips: the map and the card go on without.
            Log.w("CarNavigation", "The car didn't take the trip", e)
        }
    }

    private fun trip(guide: TurnByTurn.Guidance): Trip {
        val trip = Trip.Builder()
        val left = CarTurns.left(guide)
        if (!guide.hasTurn || left == null) return trip.setLoading(true).build()
        return trip
            .addDestination(Destination.Builder().setName(guide.to.ifBlank { "Destination" }).build(), left.build())
            .addStep(CarTurns.step(context, guide), CarTurns.toTurn(guide))
            .build()
    }

    private fun end() {
        if (!navigating) return
        navigating = false
        runCatching { manager.navigationEnded() }
    }
}
