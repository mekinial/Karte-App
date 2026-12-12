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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One car's position, as each phone sends it to the rest of the convoy. */
data class PositionUpdate(
    val carId: String,
    val driver: String,
    val position: LatLng,
    val speedKmh: Double,
    val atEpochMs: Long,
)

/**
 * A short message to the whole convoy ("Need fuel"). [kind] marks the ones that change the
 * convoy for everyone: setting off from the meeting point, or the organiser ending it.
 */
data class ConvoyMessage(val from: String, val text: String, val atEpochMs: Long, val kind: String = CHAT) {
    companion object {
        const val CHAT = "chat"
        const val SET_OFF = "set_off"
        const val END = "end"
        /** A road report (police, hazard…); see [RoadReports]. */
        const val REPORT = "report"
    }
}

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
 * the route. Every phone runs its own copy and works out the same state from the same stream.
 *
 * When it starts in [ConvoyPhase.GATHERING], everyone going is listed and counted in as their
 * phone reports a position at the meeting point. It sets off when everyone is there, or when
 * anyone sends Set off. The organiser's End reaches everyone; anyone else ending only leaves.
 *
 * A car not heard from for [staleAfterMs] (or never heard from once driving) is listed in
 * [ConvoyState.signalLostIds] and left out of the gap check, so one phone losing signal in a
 * tunnel doesn't set off a false regroup alert.
 */
class LiveConvoy(
    private val convoyId: String,
    private val meet: Meet,
    private val backend: ConvoyBackend,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val maxGapMeters: Double = 600.0,
    private val staleAfterMs: Long = 45_000,
    /** Your car (your account id), or null when only watching. */
    private val myCarId: String? = null,
    private val myName: String = "",
    private val leaderCarId: String? = null,
    startPhase: ConvoyPhase = ConvoyPhase.DRIVING,
    maxGapSeconds: Double? = null,
    /**
     * Ends the convoy in the backend (only the organiser or starter may). When set, the leader's
     * End is broadcast only after this succeeds, and [isEndedInBackend] is how others check it.
     */
    private val endInBackend: (suspend () -> Unit)? = null,
    /**
     * Whether the backend says the convoy has ended. When set, an "end" message is believed only
     * if this confirms it, so another driver in the channel can't end the convoy for everyone.
     */
    private val isEndedInBackend: (suspend () -> Boolean)? = null,
) {
    // Updated only inside _state.update, which may retry, so it is replaced rather than changed in place.
    private val lastHeard = MutableStateFlow<Map<String, Long>>(emptyMap())
    private val lastFix = MutableStateFlow<Pair<LatLng, Long>?>(null)
    private val pacer = SendPacer()
    // Quick calls that failed to send, oldest first; retried when the signal is back.
    private val pending = MutableStateFlow<List<ConvoyMessage>>(emptyList())
    // One send at a time, so queued calls go out once each and in order.
    private val sending = Mutex()
    private var endJob: Job? = null
    private var lastEndCheckAt = 0L

    /** False when the organiser's End couldn't reach the backend, so the others weren't told. */
    var endedForEveryone: Boolean = true
        private set

    /** Your speed from the last two GPS fixes, km/h. */
    var mySpeedKmh: Double = 0.0
        private set
    private val _state = MutableStateFlow(
        ConvoyState(
            route = meet.route,
            // While gathering, everyone going is listed (at the start) so the head count has a total.
            cars = if (startPhase == ConvoyPhase.GATHERING) {
                meet.going.map { Car(carIdOf(it), it.driver, 0.0, 0.0) }
            } else {
                emptyList()
            },
            maxGapMeters = maxGapMeters,
            maxGapSeconds = maxGapSeconds,
            title = meet.title,
            destinationName = meet.destination.name,
            myCarId = myCarId,
            phase = startPhase,
            meetingPointName = meet.meetingPoint.name,
            leaderCarId = leaderCarId,
            stops = meet.stops,
            via = meet.via,
        ),
    )
    val state: StateFlow<ConvoyState> = _state
    private var jobs: List<Job> = emptyList()

    fun start() {
        if (jobs.isNotEmpty()) return
        jobs = listOf(
            scope.launch { backend.positions(convoyId).collect { onPosition(it) } },
            scope.launch { backend.messages(convoyId).collect { onMessage(it) } },
        )
    }

    fun stop() {
        jobs.forEach { it.cancel() }
        jobs = emptyList()
    }

    /**
     * Re-checks who has gone quiet, and retries quick calls that couldn't be sent. Call every few
     * seconds; positions arriving also refresh it.
     */
    fun refresh() {
        _state.update { s ->
            withStaleness(s).let { it.copy(reports = RoadReports.prune(it.reports, clock(), it.carsInOrder.lastOrNull()?.metersAlongRoute)) }
        }
        if (pending.value.isNotEmpty()) scope.launch { flushPending() }
        val me = myCarId
        val fix = lastFix.value
        val now = clock()
        if (me != null && fix != null && !_state.value.isEnded && pacer.heartbeatDue(now)) {
            pacer.sent(now, fix.first)
            val update = PositionUpdate(me, myName, fix.first, 0.0, now)
            onPosition(update)
            scope.launch { setConnected(runCatching { backend.publish(convoyId, update) }.isSuccess) }
        }
        // An End sent while this phone had no signal is never repeated, so ask the backend now and then.
        val check = isEndedInBackend
        if (check != null && !_state.value.isEnded && now - lastEndCheckAt >= END_CHECK_MS) {
            lastEndCheckAt = now
            scope.launch { if (runCatching { check() }.getOrDefault(false)) apply(ConvoyMessage("Organiser", "Ended the convoy", now, ConvoyMessage.END)) }
        }
    }

    /**
     * Sends your GPS fix to the convoy. Returns false (and sends nothing) once the convoy has ended,
     * or when you're far from the route while driving.
     */
    fun updateMyPosition(position: LatLng): Boolean {
        val s = _state.value
        val me = myCarId ?: return false
        if (s.isEnded) return false
        val farOff = s.route.project(position).metersOffRoute > ConvoySimulator.MAX_METERS_OFF_ROUTE
        // On the way to the meeting point (from home, say) nothing is sent until you're close.
        val notShared = if (s.isGathering) farOff && distanceMeters(meet.meetingPoint.location, position) > GATHER_SHARE_METERS else farOff
        if (notShared) {
            // The heartbeat would keep showing you where you were; let the others see you've gone quiet instead.
            lastFix.value = null
            return false
        }
        val now = clock()
        val previous = lastFix.value
        lastFix.value = position to now
        val speedKmh = previous
            ?.takeIf { now > it.second }
            ?.let { (p, t) -> distanceMeters(p, position) / ((now - t) / 1000.0) * 3.6 }
            ?: 0.0
        mySpeedKmh = speedKmh
        val update = PositionUpdate(me, myName, position, speedKmh, now)
        // Your own car moves on your screen with every fix; the convoy hears from you at the pacer's rate.
        onPosition(update)
        if (pacer.shouldSend(now, position, speedKmh, s)) {
            pacer.sent(now, position)
            scope.launch {
                val ok = runCatching { backend.publish(convoyId, update) }.isSuccess
                setConnected(ok)
                if (ok && pending.value.isNotEmpty()) flushPending()
            }
        }
        return true
    }

    fun sendQuickCall(text: String) = send(text, ConvoyMessage.CHAT)

    fun requestRegroup() = send("Regroup: slowing down so everyone can catch up", ConvoyMessage.CHAT)

    /** Reports police, a hazard… where your car is now, to this convoy only. */
    fun report(kind: ReportKind) {
        val at = _state.value.myCar?.metersAlongRoute ?: return
        send(RoadReports.encode(kind, at), ConvoyMessage.REPORT)
    }

    /** Leaves the meeting point now, for everyone. */
    fun setOff() {
        if (_state.value.isGathering) send("Set off", ConvoyMessage.SET_OFF)
    }

    /**
     * Stops sharing your location with this convoy. When you lead it, it ends for everyone.
     * Returns true when it ended for everyone.
     */
    fun end(): Boolean {
        val forEveryone = myCarId != null && myCarId == leaderCarId
        if (forEveryone) {
            endJob = scope.launch {
                val end = endInBackend
                // A weak signal often fails once; try a few times before giving up.
                var ok = end == null
                for (wait in listOf(0L, 2_000L, 5_000L)) {
                    if (ok) break
                    delay(wait)
                    ok = runCatching { end!!() }.isSuccess
                }
                if (!ok) {
                    endedForEveryone = false
                    return@launch
                }
                for (wait in listOf(0L, 2_000L)) {
                    delay(wait)
                    if (runCatching { backend.send(convoyId, ConvoyMessage(myName, "Ended the convoy", clock(), ConvoyMessage.END)) }.isSuccess) break
                }
            }
        }
        _state.update { it.copy(phase = ConvoyPhase.ENDED, myPositionFromGps = false) }
        return forEveryone
    }

    /** Waits until the organiser's End has gone out (or failed); see [endedForEveryone]. */
    suspend fun awaitEnd() {
        endJob?.join()
    }

    private fun send(text: String, kind: String) {
        val message = ConvoyMessage(myName, text, clock(), kind)
        scope.launch {
            sending.withLock { sendNow(message) }
        }
    }

    private suspend fun sendNow(message: ConvoyMessage) {
        if (pending.value.isNotEmpty() || runCatching { backend.send(convoyId, message) }.isFailure) {
            // Offline: keep it, in order, and show it as waiting.
            pending.update { it + message }
            setConnected(false)
        } else {
            setConnected(true)
        }
    }

    private suspend fun flushPending() = sending.withLock {
        while (true) {
            val next = pending.value.firstOrNull() ?: break
            if (runCatching { backend.send(convoyId, next) }.isFailure) {
                setConnected(false)
                return@withLock
            }
            pending.update { it.drop(1) }
        }
        setConnected(true)
    }

    private fun setConnected(ok: Boolean) {
        _state.update { it.copy(connectionLost = !ok, queuedMessages = pending.value.size) }
    }

    private fun onMessage(m: ConvoyMessage) {
        val check = isEndedInBackend
        if (m.kind == ConvoyMessage.END && check != null) {
            scope.launch {
                for (wait in listOf(0L, 2_000L, 5_000L)) {
                    delay(wait)
                    val ended = runCatching { check() }
                    if (ended.getOrNull() == true) return@launch apply(m)
                    if (ended.isSuccess) return@launch // the backend says it's still on: someone else sent it
                }
            }
            return
        }
        apply(m)
    }

    private fun apply(m: ConvoyMessage) {
        _state.update { s ->
            val text = if (m.kind == ConvoyMessage.REPORT) RoadReports.note(m.text) else m.text
            val withNote = s.copy(messages = (listOf("${m.from}: $text") + s.messages).take(5))
            when (m.kind) {
                ConvoyMessage.REPORT -> RoadReports.decode(m.from, m.text, m.atEpochMs)
                    ?.let { withNote.copy(reports = RoadReports.add(s.reports, it)) } ?: withNote
                ConvoyMessage.SET_OFF -> if (s.isGathering) withoutNoShows(withNote.copy(phase = ConvoyPhase.DRIVING)) else withNote
                ConvoyMessage.END -> withNote.copy(phase = ConvoyPhase.ENDED, myPositionFromGps = false)
                else -> withNote
            }
        }
    }

    private fun onPosition(update: PositionUpdate) {
        // Your own position echoed back by the channel is older than what the GPS already showed.
        if (update.carId == myCarId && update.atEpochMs < (lastHeard.value[update.carId] ?: 0L)) return
        val previous = _state.value.cars.firstOrNull { it.id == update.carId }?.metersAlongRoute
        val onRoute = meet.route.projectNear(update.position, previous ?: 0.0)
        lastHeard.update { it + (update.carId to update.atEpochMs) }
        _state.update { s ->
            if (s.isEnded) return@update s
            val car = Car(update.carId, update.driver, onRoute.metersAlong, update.speedKmh)
            var next = s.copy(
                cars = s.cars.filterNot { it.id == update.carId } + car,
                myPositionFromGps = s.myPositionFromGps || update.carId == myCarId,
            )
            if (s.isGathering && CheckIn.isAt(meet.meetingPoint.location, update.position)) {
                next = next.copy(checkedInIds = next.checkedInIds + update.carId)
                if (next.checkedInIds.containsAll(next.cars.map { it.id })) {
                    next = next.copy(
                        phase = ConvoyPhase.DRIVING,
                        messages = (listOf("Everyone's here, setting off") + next.messages).take(5),
                    )
                }
            }
            withStaleness(next)
        }
    }

    // Someone who said Going but never opened the convoy isn't driving; counting them would leave
    // a car parked at the meeting point for the rest of the drive. They're added back if they turn up.
    private fun withoutNoShows(s: ConvoyState): ConvoyState {
        val heard = lastHeard.value
        return s.copy(cars = s.cars.filter { it.id in heard })
    }

    private fun withStaleness(s: ConvoyState): ConvoyState {
        val now = clock()
        val heard = lastHeard.value
        val stale = heard.filterValues { now - it > staleAfterMs }.keys
        // Once on the road, a car whose phone has never reported can't be placed, so it isn't judged.
        val neverHeard = if (s.isGathering) emptySet() else s.cars.map { it.id }.filterNot { it in heard }.toSet()
        return s.copy(signalLostIds = stale + neverHeard)
    }

    private fun carIdOf(rsvp: Rsvp) = rsvp.userId.ifEmpty { rsvp.driver }

    companion object {
        /** How often a phone asks the backend whether the convoy has ended. */
        const val END_CHECK_MS = 60_000L
        /** While gathering, your position is shared only this close to the meeting point (or on the route). */
        const val GATHER_SHARE_METERS = 2_000.0
    }
}
