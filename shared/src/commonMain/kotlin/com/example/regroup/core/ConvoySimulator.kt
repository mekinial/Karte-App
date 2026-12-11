package com.example.regroup.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Fake convoy so the apps work with no backend. Five cars drive a demo route;
 * one gets stuck at lights every couple of minutes so the regroup alert fires.
 *
 * Replace with live positions from the backend (one realtime channel per convoy).
 * The phone screen and the car screen both read the same state, so they stay in step.
 * Shared by the Android app and the iPhone app.
 */
object ConvoySimulator {
    private const val MAX_GAP_METERS = 600.0
    private const val SPEED_UP = 4.0 // run the demo 4x faster than real time
    private const val REGROUP_SECONDS = 25
    private const val REGROUP_SPEED_KMH = 30.0

    // Demo route only: rough points from Marina Bay to Woodlands, Singapore.
    private val route = Route(
        listOf(
            LatLng(1.2834, 103.8607),
            LatLng(1.3000, 103.8450),
            LatLng(1.3300, 103.8420),
            LatLng(1.3600, 103.8300),
            LatLng(1.3900, 103.8050),
            LatLng(1.4200, 103.7800),
            LatLng(1.4430, 103.7690),
        ),
    )

    private val cruiseKmh = mapOf("c1" to 70.0, "c2" to 71.0, "c3" to 70.0, "c4" to 72.0, "c5" to 71.0)

    private fun startingCars() = listOf(
        Car("c1", "Aisha (leader)", 900.0, 0.0),
        Car("c2", "Ben", 820.0, 0.0),
        Car("c3", "Chen", 740.0, 0.0),
        Car("c4", "Dev", 660.0, 0.0),
        Car("c5", "Ethan", 580.0, 0.0),
    )

    private val _state = MutableStateFlow(ConvoyState(route, startingCars(), MAX_GAP_METERS))
    val state: StateFlow<ConvoyState> = _state

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val started = MutableStateFlow(false)
    private val regroupSecondsLeft = MutableStateFlow(0)

    /** The latest state. Swift reads this instead of the StateFlow. */
    fun current(): ConvoyState = _state.value

    fun start() {
        if (!started.compareAndSet(expect = false, update = true)) return
        scope.launch {
            var tick = 0
            while (isActive) {
                delay(1000)
                tick++
                _state.update { step(it, tick) }
            }
        }
    }

    /**
     * Calls [onChange] with every new state, on a background thread.
     * Swift uses this; call [Watcher.cancel] when the screen goes away.
     */
    fun watch(onChange: (ConvoyState) -> Unit): Watcher =
        Watcher(scope.launch { state.collect { onChange(it) } })

    /** Leader-side cars slow down for a while so the cut-off cars can catch up. */
    fun requestRegroup() {
        regroupSecondsLeft.value = REGROUP_SECONDS
        sendQuickCall("Leader", "Slowing down so everyone can catch up")
    }

    fun sendQuickCall(from: String, text: String) {
        _state.update { it.copy(messages = (listOf("$from: $text") + it.messages).take(5)) }
    }

    private fun step(s: ConvoyState, tick: Int): ConvoyState {
        val cutOffIds = s.cutOffIds
        val regrouping = regroupSecondsLeft.value > 0
        if (regrouping) regroupSecondsLeft.update { (it - 1).coerceAtLeast(0) }

        val cars = s.cars.map { car ->
            val speed = when {
                car.id == "c4" && tick % 120 in 20..45 -> 0.0 // stuck at a red light
                regrouping && car.id !in cutOffIds -> REGROUP_SPEED_KMH
                else -> cruiseKmh.getValue(car.id)
            }
            car.copy(metersAlongRoute = car.metersAlongRoute + speed / 3.6 * SPEED_UP, speedKmh = speed)
        }

        // Loop the demo when the leader reaches the end of the route.
        val leader = cars.maxOf { it.metersAlongRoute }
        return if (leader >= route.lengthMeters) {
            s.copy(cars = startingCars(), messages = listOf("Arrived. Restarting the demo drive") + s.messages.take(4))
        } else {
            s.copy(cars = cars)
        }
    }
}

class Watcher internal constructor(private val job: Job) {
    fun cancel() = job.cancel()
}
