package com.example.regroup.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One car's position, as each phone sends it to the rest of the convoy. */
data class PositionUpdate(
    val carId: String,
    val driver: String,
    val position: LatLng,
    val speedKmh: Double,
    val atEpochMs: Long,
)

/** A short message to the whole convoy ("Need fuel"). */
data class ConvoyMessage(val from: String, val text: String, val atEpochMs: Long)

/**
 * How phones in a convoy reach each other. The plan is one realtime channel per convoy
 * (see docs/BACKEND.md); [InMemoryConvoyBackend] stands in for it in tests and demos.
 */
interface ConvoyBackend {
    suspend fun publish(convoyId: String, update: PositionUpdate)
    fun positions(convoyId: String): Flow<PositionUpdate>
    suspend fun send(convoyId: String, message: ConvoyMessage)
    fun messages(convoyId: String): Flow<ConvoyMessage>
}

/** Everything in one process: lets tests run several "phones" against each other. */
class InMemoryConvoyBackend : ConvoyBackend {
    private data class Tagged<T>(val convoyId: String, val value: T)

    private val positionBus = MutableSharedFlow<Tagged<PositionUpdate>>(extraBufferCapacity = 256)
    private val messageBus = MutableSharedFlow<Tagged<ConvoyMessage>>(extraBufferCapacity = 64)

    override suspend fun publish(convoyId: String, update: PositionUpdate) = positionBus.emit(Tagged(convoyId, update))

    override fun positions(convoyId: String): Flow<PositionUpdate> =
        positionBus.filter { it.convoyId == convoyId }.map { it.value }

    override suspend fun send(convoyId: String, message: ConvoyMessage) = messageBus.emit(Tagged(convoyId, message))

    override fun messages(convoyId: String): Flow<ConvoyMessage> =
        messageBus.filter { it.convoyId == convoyId }.map { it.value }
}

/**
 * A real convoy: positions come from every phone through a [ConvoyBackend] and are snapped onto
 * the route. This is what replaces [ConvoySimulator] once there is a backend.
 *
 * A car not heard from for [staleAfterMs] is listed in [ConvoyState.signalLostIds] and left out of
 * the gap check, so one phone losing signal in a tunnel doesn't set off a false regroup alert.
 */
class LiveConvoy(
    private val convoyId: String,
    private val meet: Meet,
    private val backend: ConvoyBackend,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val maxGapMeters: Double = 600.0,
    private val staleAfterMs: Long = 45_000,
) {
    // Updated only inside _state.update, which may retry, so it is replaced rather than changed in place.
    private val lastHeard = MutableStateFlow<Map<String, Long>>(emptyMap())
    private val _state = MutableStateFlow(
        ConvoyState(
            route = meet.route,
            cars = emptyList(),
            maxGapMeters = maxGapMeters,
            title = meet.title,
            destinationName = meet.destination.name,
        ),
    )
    val state: StateFlow<ConvoyState> = _state
    private var jobs: List<Job> = emptyList()

    fun start() {
        if (jobs.isNotEmpty()) return
        jobs = listOf(
            scope.launch { backend.positions(convoyId).collect { onPosition(it) } },
            scope.launch {
                backend.messages(convoyId).collect { m ->
                    _state.update { it.copy(messages = (listOf("${m.from}: ${m.text}") + it.messages).take(5)) }
                }
            },
        )
    }

    fun stop() {
        jobs.forEach { it.cancel() }
        jobs = emptyList()
    }

    /** Re-checks who has gone quiet. Call every few seconds; positions arriving also refresh it. */
    fun refresh() = _state.update { withStaleness(it) }

    private fun onPosition(update: PositionUpdate) {
        val onRoute = meet.route.project(update.position)
        lastHeard.update { it + (update.carId to update.atEpochMs) }
        _state.update { s ->
            val car = Car(update.carId, update.driver, onRoute.metersAlong, update.speedKmh)
            withStaleness(s.copy(cars = s.cars.filterNot { it.id == update.carId } + car))
        }
    }

    private fun withStaleness(s: ConvoyState): ConvoyState {
        val now = clock()
        val stale = lastHeard.value.filterValues { now - it > staleAfterMs }.keys
        return s.copy(signalLostIds = stale)
    }
}
