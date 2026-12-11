package com.example.regroup.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Runs the convoy for a meet. The other cars are simulated so the apps work with no backend;
 * your own car follows the phone's GPS when you are near the route, and is simulated otherwise.
 * One car gets stuck at lights for a while so the regroup alert fires.
 *
 * Replace the simulated cars with live positions from the backend (one realtime channel per convoy).
 * The phone screen and the car screen both read the same state, so they stay in step.
 * Shared by the Android app and the iPhone app.
 */
object ConvoySimulator {
    /** The name this phone's driver uses in RSVPs until there are accounts. */
    const val ME = "You"
    const val MY_CAR_ID = "me"

    /** A GPS fix further than this from the route is ignored (wrong place, or a bad fix). */
    const val MAX_METERS_OFF_ROUTE = 1000.0

    private const val MAX_GAP_METERS = 600.0
    private const val SPEED_UP = 4.0 // run the demo 4x faster than real time
    private const val REGROUP_SECONDS = 25
    private const val REGROUP_SPEED_KMH = 30.0
    private const val CAR_SPACING_METERS = 80.0

    private val _state = MutableStateFlow(stateFor(SampleMeets.sundayRun(0)))
    val state: StateFlow<ConvoyState> = _state

    private val ticking = MutableStateFlow(false)
    private val regroupSecondsLeft = MutableStateFlow(0)
    private val tick = MutableStateFlow(0)

    /** The latest state. Swift reads this instead of the StateFlow. */
    fun current(): ConvoyState = _state.value

    /** Makes sure the convoy is moving. Starts the demo convoy if none was started. */
    fun start() {
        if (!ticking.compareAndSet(expect = false, update = true)) return
        sharedScope.launch {
            while (isActive) {
                delay(1000)
                val t = tick.value + 1
                tick.value = t
                _state.update { step(it, t) }
            }
        }
    }

    /** Starts a fresh convoy for [meet], with everyone who said they're going. */
    fun startConvoy(meet: Meet) {
        regroupSecondsLeft.value = 0
        tick.value = 0
        _state.value = stateFor(meet)
        start()
    }

    /**
     * Places your car from a GPS fix. Returns false (and changes nothing) when you are
     * not in this convoy or too far from the route; your car is then simulated.
     */
    fun updateMyPosition(position: LatLng): Boolean {
        val s = _state.value
        if (s.myCarId == null) return false
        val onRoute = s.route.project(position)
        if (onRoute.metersOffRoute > MAX_METERS_OFF_ROUTE) {
            if (s.myPositionFromGps) _state.update { it.copy(myPositionFromGps = false) }
            return false
        }
        _state.update { current ->
            current.copy(
                cars = current.cars.map { if (it.id == MY_CAR_ID) it.copy(metersAlongRoute = onRoute.metersAlong) else it },
                myPositionFromGps = true,
            )
        }
        return true
    }

    /** Watches every new state, on a background thread. For Swift. */
    fun watch(onChange: (ConvoyState) -> Unit): Watcher =
        Watcher(sharedScope.launch { state.collect { onChange(it) } })

    /** Leader-side cars slow down for a while so the cut-off cars can catch up. */
    fun requestRegroup() {
        regroupSecondsLeft.value = REGROUP_SECONDS
        sendQuickCall("Leader", "Slowing down so everyone can catch up")
    }

    fun sendQuickCall(from: String, text: String) {
        _state.update { it.copy(messages = (listOf("$from: $text") + it.messages).take(5)) }
    }

    private fun stateFor(meet: Meet): ConvoyState {
        // The organiser leads; everyone else follows in the order they said yes.
        val going = meet.going.sortedBy { if (it.driver == meet.organiser) 0 else 1 }
        val cars = going.mapIndexed { i, rsvp ->
            Car(
                id = if (rsvp.driver == ME) MY_CAR_ID else "c$i",
                driver = if (rsvp.driver == meet.organiser) "${rsvp.driver} (leader)" else rsvp.driver,
                metersAlongRoute = (going.size - 1 - i) * CAR_SPACING_METERS,
                speedKmh = 0.0,
            )
        }
        return ConvoyState(
            route = meet.route,
            cars = cars,
            maxGapMeters = MAX_GAP_METERS,
            title = meet.title,
            destinationName = meet.destination.name,
            myCarId = cars.firstOrNull { it.id == MY_CAR_ID }?.id,
        )
    }

    private fun step(s: ConvoyState, tick: Int): ConvoyState {
        val cutOffIds = s.cutOffIds
        val regrouping = regroupSecondsLeft.value > 0
        if (regrouping) regroupSecondsLeft.update { (it - 1).coerceAtLeast(0) }
        val end = s.route.lengthMeters
        val wasAllArrived = s.allArrived

        val cars = s.cars.mapIndexed { i, car ->
            val gpsControlled = car.id == MY_CAR_ID && s.myPositionFromGps
            val arrived = car.metersAlongRoute >= end
            val speed = when {
                gpsControlled || arrived -> 0.0
                i == 3 && tick % 120 in 20..45 -> 0.0 // the 4th car gets stuck at a red light
                regrouping && car.id !in cutOffIds -> REGROUP_SPEED_KMH
                else -> 70.0 + (i % 3 - 1)
            }
            if (gpsControlled) car else car.copy(
                metersAlongRoute = (car.metersAlongRoute + speed / 3.6 * SPEED_UP).coerceAtMost(end),
                speedKmh = speed,
            )
        }
        val next = s.copy(cars = cars)
        return if (!wasAllArrived && next.allArrived) {
            next.copy(messages = (listOf("Everyone has arrived at ${s.destinationName}") + s.messages).take(5))
        } else {
            next
        }
    }
}
