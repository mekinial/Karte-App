package com.mekinial.karte.core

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
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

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
 * [carId] is the sender's car (their account id), so the others can show the name they know.
 */
data class ConvoyMessage(
    val from: String,
    val text: String,
    val atEpochMs: Long,
    val kind: String = CHAT,
    val carId: String = "",
) {
    companion object {
        const val CHAT = "chat"
        const val SET_OFF = "set_off"
        const val END = "end"
        /** A road report (police, hazard…); see [RoadReports]. */
        const val REPORT = "report"
        /** The sender's car look, as [CarLook.encode] writes it. Older apps drop it (it isn't in their KINDS). */
        const val LOOK = "look"
        /** The sender braked hard to a stop (see [SuddenStops]). Older apps drop it (it isn't in their KINDS). */
        const val STOP = "stop"
        /**
         * The sender left the convoy (their End, when they don't lead it), so the others stop waiting
         * for them. Older apps drop it (it isn't in their KINDS) and show the car as "no signal".
         */
        const val LEFT = "left"
        val KINDS = setOf(CHAT, SET_OFF, END, REPORT, LOOK, STOP, LEFT)
    }
}

/**
 * Checks what arrives over a convoy's channel before it is used. The channel only lets in drivers
 * going to the meet, but it can't tell who sent what, so everything on it is treated as untrusted:
 * texts and names are cut short, numbers are kept in range, and anything that makes no sense is dropped.
 */
object ConvoyInput {
    /** The longest chat or quick message, sent or shown. */
    const val MAX_TEXT = 200
    /** The longest name shown (profiles allow 40). */
    const val MAX_NAME = 40
    const val MAX_ID = 64
    /** Faster than any car on a road: a higher speed is a bad reading. */
    const val MAX_SPEED_KMH = 400.0
    /** How far ahead of this phone's clock a sender's time may be (clocks differ a little). */
    const val MAX_CLOCK_AHEAD_MS = 60_000L

    fun text(t: String): String = t.take(MAX_TEXT)

    fun name(n: String): String = n.trim().take(MAX_NAME)

    /** [u] made safe to use, or null when it can't be: no car id, or a position off the map. */
    fun position(u: PositionUpdate, now: Long): PositionUpdate? {
        val id = u.carId.trim()
        if (id.isEmpty() || id.length > MAX_ID) return null
        val lat = u.position.lat
        val lng = u.position.lng
        if (!lat.isFinite() || !lng.isFinite() || lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
        val speed = u.speedKmh.takeIf { it.isFinite() }?.coerceIn(0.0, MAX_SPEED_KMH) ?: 0.0
        return PositionUpdate(id, name(u.driver), u.position, speed, time(u.atEpochMs, now))
    }

    /** [m] made safe to use, or null when its kind is unknown. */
    fun message(m: ConvoyMessage, now: Long): ConvoyMessage? {
        if (m.kind !in ConvoyMessage.KINDS) return null
        val id = m.carId.trim()
        if (id.length > MAX_ID) return null
        return ConvoyMessage(name(m.from), text(m.text), time(m.atEpochMs, now), m.kind, id)
    }

    // A time far in the future would keep a car looking "heard from" for ever.
    private fun time(at: Long, now: Long) = if (at < 0 || at > now + MAX_CLOCK_AHEAD_MS) now else at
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
 * tunnel doesn't set off a false split alert.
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
    /**
     * The meet's latest Going list from the backend. Asked (now and then) when a car the convoy
     * doesn't know turns up, so someone who said Going after the convoy started is let in.
     */
    private val latestGoing: (suspend () -> List<Rsvp>)? = null,
    /** Times how often [latestGoing] is asked. Not the wall clock, which can jump. */
    private val timeSource: TimeSource = TimeSource.Monotonic,
    /** How your car is drawn on the others' maps; sent when you join and again now and then. */
    private val myLook: CarLook? = null,
) {
    // Who may be in this convoy: car id to the name the meet knows them by. Only meets from the
    // backend (whose answers carry account ids) are checked; practice meets have no accounts.
    private val checksRoster = meet.going.any { it.userId.isNotEmpty() }
    private val roster = MutableStateFlow(rosterOf(meet.going))
    // The positions and messages collectors both ask for the Going list; this guards the three below.
    private val rosterLock = Mutex()
    private var lastRosterAsk: TimeMark? = null
    private var rosterAskScheduled = false
    // Messages from cars not (yet) in the Going list, oldest first, kept until the list is asked again.
    private val waitingForRoster = ArrayDeque<ConvoyMessage>()
    // Updated only inside _state.update, which may retry, so it is replaced rather than changed in place.
    // By this phone's clock (when each car's last position arrived), so a phone whose clock is
    // wrong isn't shown as "no signal" for the whole drive.
    private val lastHeard = MutableStateFlow<Map<String, Long>>(emptyMap())
    // Each car's newest position time by its own clock: an older one arriving late is dropped.
    // Where each car last said it was, and when that arrived (this phone's clock).
    private val placed = MutableStateFlow<Map<String, Placed>>(emptyMap())
    // Since when sending has failed, and how many times; null while it works.
    private val failing = MutableStateFlow<Pair<Long, Int>?>(null)
    private val lastSentTime = MutableStateFlow<Map<String, Long>>(emptyMap())
    // Cars that said they left, and when (this phone's clock): their last positions still in flight are dropped.
    private val leftAt = MutableStateFlow<Map<String, Long>>(emptyMap())
    private val lastFix = MutableStateFlow<Pair<LatLng, Long>?>(null)
    // When each car started going slow (see SlowTraffic), by this phone's clock.
    private val slowWatch = MutableStateFlow(SlowTraffic.Watch())
    private val stopDetector = SuddenStopDetector()
    private val pacer = SendPacer()
    // Quick calls that failed to send, oldest first; retried when the signal is back.
    private val pending = MutableStateFlow<List<ConvoyMessage>>(emptyList())
    // One send at a time, so queued calls go out once each and in order.
    private val sending = Mutex()
    private var endJob: Job? = null
    private var lastEndCheckAt = 0L
    // When your look was last sent, and the cars heard from by then: a car heard from since gets it again.
    private var lookSentAt: Long? = null
    private var lookSentTo: Set<String> = emptySet()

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
            // Until a car's own look arrives, its shape is guessed from the car name its driver gave.
            looks = meet.going.associate { carIdOf(it) to CarLook.guess(it.car) } +
                listOfNotNull(myCarId?.let { id -> myLook?.let { id to it } }),
        ),
    )
    val state: StateFlow<ConvoyState> = _state
    private var jobs: List<Job> = emptyList()

    fun start() {
        if (jobs.isNotEmpty()) return
        jobs = listOf(
            scope.launch { backend.positions(convoyId).collect { onRemotePosition(it) } },
            scope.launch { backend.messages(convoyId).collect { onRemoteMessage(it) } },
        )
        sendLookIfDue()
    }

    /**
     * Sends your car's look to the convoy: when you join, when a car you haven't sent it to turns up,
     * and every [LOOK_RESEND_MS] for anyone who missed it. Not queued when offline (the next one
     * goes out soon enough), and never shown as a message.
     */
    private fun sendLookIfDue() {
        val me = myCarId ?: return
        val look = myLook ?: return
        if (_state.value.isEnded) return
        val now = clock()
        val heard = lastHeard.value.keys - me
        val sentAt = lookSentAt
        if (sentAt != null && now - sentAt < LOOK_RESEND_MS && lookSentTo.containsAll(heard)) return
        lookSentAt = now
        lookSentTo = heard
        val message = ConvoyMessage(ConvoyInput.name(myName), look.encode(), now, ConvoyMessage.LOOK, me)
        scope.launch { if (runCatching { backend.send(convoyId, message) }.isFailure) lookSentAt = null }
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
            withStaleness(s).let {
                it.copy(
                    reports = RoadReports.prune(it.reports, clock(), it.carsInOrder.lastOrNull()?.metersAlongRoute),
                    suddenStops = SuddenStops.prune(it.suddenStops, clock(), it.cars),
                    calls = ConvoyCall.prune(it.calls, clock()),
                    connectionLost = isOffline(clock()),
                )
            }
        }
        if (pending.value.isNotEmpty()) scope.launch { flushPending() }
        sendLookIfDue()
        val me = myCarId
        val fix = lastFix.value
        val now = clock()
        // Only for a car that was stopped or crawling when its fixes stopped: a parked phone gets no new
        // fixes. A car that was moving and went quiet is in a tunnel (or lost GPS): it must show as
        // "no signal", not as a car stopped at the tunnel entrance that warns everyone behind.
        if (me != null && fix != null && !_state.value.isEnded && mySpeedKmh < HEARTBEAT_MAX_KMH && pacer.heartbeatDue(now, _state.value.cars.size)) {
            pacer.sent(now, fix.first, 0.0)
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
     * or when you're nowhere near the drive. [gpsSpeedKmh] is the speed the phone's GPS measured
     * (null when it has none): steadier than working it out from two fixes, which a jump of the
     * position between tall buildings turns into a burst of speed and then a "sudden stop".
     * [ageMs] is how long ago the GPS measured it: one handed over late mustn't look like harder braking.
     */
    fun updateMyPosition(position: LatLng, gpsSpeedKmh: Double? = null, ageMs: Long = 0): Boolean {
        val s = _state.value
        if (myCarId == null || s.isEnded) return false
        val offRoute = s.route.project(position).metersOffRoute
        // On the way to the meeting point (from home, say) nothing is sent until you're close. Once on
        // the road, a detour or wrong turn is still shared (the others see where you are, "off route"),
        // unless you're so far off you've plainly left the drive.
        val notShared = if (s.isGathering) {
            offRoute > ConvoySimulator.MAX_METERS_OFF_ROUTE && distanceMeters(meet.meetingPoint.location, position) > GATHER_SHARE_METERS
        } else {
            offRoute > MAX_SHARE_OFF_ROUTE_METERS
        }
        if (notShared) {
            // The heartbeat would keep showing you where you were; let the others see you've gone quiet instead.
            lastFix.value = null
            return false
        }
        val now = clock()
        val previous = lastFix.value
        // Standing still, the GPS wanders a few metres; the car on the map shouldn't.
        val parked = previous?.first?.takeIf { gpsSpeedKmh != null && gpsSpeedKmh in 0.0..PARKED_KMH && distanceMeters(it, position) < PARKED_METERS }
        return useFix(parked ?: position, now, previous, gpsSpeedKmh, s, now - ageMs.coerceAtLeast(0))
    }

    private fun useFix(position: LatLng, now: Long, previous: Pair<LatLng, Long>?, gpsSpeedKmh: Double?, s: ConvoyState, measuredAt: Long): Boolean {
        val me = myCarId ?: return false
        lastFix.value = position to now
        val speedKmh = gpsSpeedKmh?.takeIf { it.isFinite() && it >= 0.0 }
            ?: previous
                ?.takeIf { now > it.second }
                ?.let { (p, t) -> distanceMeters(p, position) / ((now - t) / 1000.0) * 3.6 }
            ?: 0.0
        mySpeedKmh = speedKmh
        val update = PositionUpdate(me, myName, position, speedKmh, now)
        // Your own car moves on your screen with every fix; the convoy hears from you at the pacer's rate.
        onPosition(update)
        // A sudden stop goes out at once, with your position, so the cars behind are warned in seconds.
        val suddenStop = !s.isGathering && stopDetector.update(measuredAt, speedKmh)
        if (suddenStop) _state.value.myCar?.let { send(SuddenStops.encode(it.metersAlongRoute), ConvoyMessage.STOP) }
        if (suddenStop || pacer.shouldSend(now, position, speedKmh, s)) {
            pacer.sent(now, position, speedKmh)
            scope.launch {
                val ok = runCatching { backend.publish(convoyId, update) }.isSuccess
                setConnected(ok)
                if (ok && pending.value.isNotEmpty()) flushPending()
            }
        }
        return true
    }

    fun sendQuickCall(text: String) = send(text, ConvoyMessage.CHAT)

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
                    val message = ConvoyMessage(ConvoyInput.name(myName), "Ended the convoy", clock(), ConvoyMessage.END, myCarId.orEmpty())
                    if (runCatching { backend.send(convoyId, message) }.isSuccess) break
                }
            }
        } else if (myCarId != null && !_state.value.isEnded) {
            // Tell the others you've gone, so you aren't shown as "no signal" (and keeping every phone
            // on its fastest send rate) for the rest of their drive. Best effort: the channel closes soon.
            val message = ConvoyMessage(ConvoyInput.name(myName), "Left the convoy", clock(), ConvoyMessage.LEFT, myCarId)
            scope.launch { runCatching { backend.send(convoyId, message) } }
        }
        _state.update { it.copy(phase = ConvoyPhase.ENDED, myPositionFromGps = false, messages = emptyList(), calls = emptyList()) }
        return forEveryone
    }

    /** Waits until the organiser's End has gone out (or failed); see [endedForEveryone]. */
    suspend fun awaitEnd() {
        endJob?.join()
    }

    private fun send(text: String, kind: String) {
        val message = ConvoyMessage(ConvoyInput.name(myName), ConvoyInput.text(text), clock(), kind, myCarId.orEmpty())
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

    /**
     * One position that didn't get through happens on any drive, and the next is seconds away: only
     * [OFFLINE_AFTER_MS] without a single one counts as no signal. A call of yours that's waiting shows at once.
     */
    private fun setConnected(ok: Boolean) {
        val now = clock()
        if (ok) failing.value = null else failing.update { it?.copy(second = it.second + 1) ?: (now to 1) }
        _state.update { it.copy(connectionLost = isOffline(now), queuedMessages = pending.value.size) }
    }

    private fun isOffline(now: Long): Boolean =
        failing.value?.let { (since, times) -> pending.value.isNotEmpty() || (times > 1 && now - since >= OFFLINE_AFTER_MS) } ?: false

    /**
     * A message from the channel. In a meet from the backend it must come from a car in the meet,
     * and is shown under the name the meet knows that car by, not the name it claims.
     */
    private suspend fun onRemoteMessage(raw: ConvoyMessage) {
        val clean = ConvoyInput.message(raw, clock()) ?: return
        if (!checksRoster) return onMessage(clean)
        if (clean.carId.isEmpty()) return
        if (clean.carId !in roster.value) {
            // Maybe someone who said Going after the convoy started: keep it (a few at most) until
            // the latest Going list is in, so their Set off or road report isn't lost.
            val waiting = rosterLock.withLock {
                if (clean.carId in roster.value) return@withLock false
                if (waitingForRoster.size >= MAX_WAITING_MESSAGES) waitingForRoster.removeFirst()
                waitingForRoster.addLast(clean)
                true
            }
            if (waiting) {
                askForLatestGoing()
                return
            }
        }
        deliverFromRoster(clean)
    }

    /** Shows [clean] under the meet's name for its car, if the car is in the meet. */
    private fun deliverFromRoster(clean: ConvoyMessage) {
        val name = roster.value[clean.carId] ?: return
        // Only the organiser can end the convoy for everyone: an End signed by another car is plainly not theirs.
        if (clean.kind == ConvoyMessage.END && leaderCarId != null && clean.carId != leaderCarId) return
        onMessage(clean.copy(from = name))
    }

    /**
     * A position from the channel. Your own car is placed from your GPS, so the channel's copy of it
     * is ignored (and nobody else can move it on your screen). In a meet from the backend, positions
     * from a car that isn't going are dropped, and the meet's name for the car is shown.
     */
    private suspend fun onRemotePosition(raw: PositionUpdate) {
        val clean = ConvoyInput.position(raw, clock()) ?: return
        if (clean.carId == myCarId) return
        // Older than one already shown for this car (it arrived late): drop it, or the car would jump back.
        // Much older isn't late: that phone's clock was fast and has been put right.
        val newest = lastSentTime.value[clean.carId]
        if (newest != null && raw.atEpochMs < newest && newest - raw.atEpochMs < LATE_POSITION_MS) return
        lastSentTime.update { it + (clean.carId to raw.atEpochMs) }
        // A position still in flight when its car left: drop it. One sent well after means they're back.
        val left = leftAt.value[clean.carId]
        if (left != null) {
            if (clock() - left < LEFT_IGNORE_MS) return
            leftAt.update { it - clean.carId }
        }
        val update = if (checksRoster) {
            val name = roster.value[clean.carId]
            if (name == null) {
                askForLatestGoing()
                return
            }
            clean.copy(driver = name)
        } else {
            clean
        }
        onPosition(update)
    }

    /**
     * Asks the backend for the meet's latest Going list: at once, or (asked less than
     * [ROSTER_ASK_MS] ago) once that time is up, so a car turning up just after another still gets
     * its turn. Only one ask is waiting or under way at a time.
     */
    private suspend fun askForLatestGoing() {
        val ask = latestGoing ?: return
        val wait = rosterLock.withLock {
            if (rosterAskScheduled) return
            rosterAskScheduled = true
            val since = lastRosterAsk?.elapsedNow() ?: return@withLock Duration.ZERO
            (ROSTER_ASK_MS.milliseconds - since).coerceAtLeast(Duration.ZERO)
        }
        scope.launch {
            if (wait > Duration.ZERO) delay(wait)
            rosterLock.withLock { lastRosterAsk = timeSource.markNow() }
            val going = runCatching { ask() }.getOrNull()
            val ready = rosterLock.withLock {
                rosterAskScheduled = false
                if (going != null) roster.update { it + rosterOf(going) }
                val known = waitingForRoster.filter { it.carId in roster.value }
                waitingForRoster.removeAll(known)
                known
            }
            ready.forEach { deliverFromRoster(it) }
        }
    }

    private fun rosterOf(going: List<Rsvp>): Map<String, String> =
        going.associate { carIdOf(it) to ConvoyInput.name(it.driver) } +
            listOfNotNull(myCarId?.let { it to ConvoyInput.name(myName) })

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
        if (m.kind == ConvoyMessage.LOOK) {
            val look = CarLook.decode(m.text) ?: return
            if (m.carId.isEmpty() || m.carId == myCarId) return
            _state.update { it.copy(looks = it.looks + (m.carId to look)) }
            return
        }
        if (m.kind == ConvoyMessage.LEFT) {
            val id = m.carId
            if (id.isEmpty() || id == myCarId) return
            val now = clock()
            leftAt.update { it + (id to now) }
            lastHeard.update { it - id }
            slowWatch.update { SlowTraffic.forget(it, id) }
            _state.update { s ->
                if (s.isEnded) return@update s
                val next = s.copy(
                    cars = s.cars.filterNot { it.id == id },
                    checkedInIds = s.checkedInIds - id,
                    messages = (listOf("${m.from}: Left the convoy") + s.messages).take(5),
                    calls = ConvoyCall.add(s.calls, ConvoyCall(id, "", "${m.from} left the convoy", now)),
                )
                withStaleness(next.copy(suddenStops = SuddenStops.prune(next.suddenStops, now, next.cars)))
            }
            return
        }
        _state.update { s ->
            val text = when (m.kind) {
                ConvoyMessage.REPORT -> RoadReports.note(m.text)
                ConvoyMessage.STOP -> SuddenStops.note(m.text)
                else -> m.text
            }
            val withNote = s.copy(messages = (listOf("${m.from}: $text") + s.messages).take(5))
            when (m.kind) {
                ConvoyMessage.REPORT -> RoadReports.decode(m.from, m.text, m.atEpochMs)
                    ?.let { withNote.copy(reports = RoadReports.add(s.reports, it)) } ?: withNote
                ConvoyMessage.STOP -> SuddenStops.decode(m.carId, m.from, m.text, m.atEpochMs)
                    ?.let { withNote.copy(suddenStops = SuddenStops.add(s.suddenStops, it)) } ?: withNote
                ConvoyMessage.SET_OFF -> if (s.isGathering) {
                    val missing = s.cars.filter { it.id !in s.checkedInIds && it.id != myCarId }.map { it.driver }
                    val call = settingOffWithout(missing)?.let { ConvoyCall("", "", it, clock()) }
                    withoutNoShows(withNote.copy(phase = ConvoyPhase.DRIVING, calls = if (call != null) ConvoyCall.add(s.calls, call) else s.calls))
                } else {
                    withNote
                }
                // What was said on the road is old news now; only how it ended stays.
                ConvoyMessage.END -> withNote.copy(phase = ConvoyPhase.ENDED, myPositionFromGps = false, messages = withNote.messages.take(1), calls = emptyList())
                // Your own calls aren't shown back to you: the button already said "Sent".
                // One that waited for signal on the sender's phone is old news: listed, but not announced.
                else -> if ((m.carId.isNotEmpty() && m.carId == myCarId) || s.isEnded || ageOf(m) > LATE_CALL_MS) withNote
                else withNote.copy(calls = ConvoyCall.add(s.calls, ConvoyCall(m.carId, m.from, m.text, clock())))
            }
        }
    }

    /**
     * How long ago [m] was sent, by this phone's clock. A sender whose clock is slow (as its last
     * position showed) isn't mistaken for one whose call waited for a signal.
     */
    private fun ageOf(m: ConvoyMessage): Long {
        val heard = lastHeard.value[m.carId]
        val sent = lastSentTime.value[m.carId]
        val slow = if (heard != null && sent != null) (heard - sent).coerceAtLeast(0) else 0
        return clock() - m.atEpochMs - slow
    }

    private fun onPosition(update: PositionUpdate) {
        val previous = _state.value.cars.firstOrNull { it.id == update.carId }?.metersAlongRoute
        val onRoute = meet.route.projectNear(update.position, previous ?: 0.0)
        val now = clock()
        lastHeard.update { it + (update.carId to now) }
        slowWatch.update { SlowTraffic.track(it, update.carId, update.speedKmh, now) }
        // Heading back (for someone, or to the meeting point): it's carried on that way.
        val back = placed.value[update.carId]?.let { last ->
            val seconds = (now - last.at) / 1000.0
            val driven = update.speedKmh / 3.6 * seconds
            // Further than it can have driven: now matched to another leg of an out-and-back route.
            if (seconds < 0.2) last.back else last.meters - onRoute.metersAlong in maxOf(BACK_METERS, driven * 0.3)..driven * 2 + JUMP_METERS
        } ?: false
        placed.update { it + (update.carId to Placed(onRoute.metersAlong, now, back)) }
        _state.update { s ->
            if (s.isEnded) return@update s
            // Well away from the route (a detour, a wrong turn): drawn where it really is, not snapped onto it.
            val offRoute = update.position.takeIf { onRoute.metersOffRoute > Car.OFF_ROUTE_METERS }
            val pace = when {
                s.isGathering || offRoute != null || update.speedKmh < SendPacer.STOPPED_KMH || onRoute.metersAlong >= s.route.lengthMeters -> null
                back -> -update.speedKmh / 3.6
                else -> update.speedKmh / 3.6
            }
            val car = Car(update.carId, update.driver, onRoute.metersAlong, update.speedKmh, offRoute, pace)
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
            withStaleness(next.copy(suddenStops = SuddenStops.prune(next.suddenStops, now, next.cars)), before = s)
        }
    }

    // Someone who said Going but never opened the convoy isn't driving; counting them would leave
    // a car parked at the meeting point for the rest of the drive. They're added back if they turn up.
    private fun withoutNoShows(s: ConvoyState): ConvoyState {
        val heard = lastHeard.value
        return s.copy(cars = s.cars.filter { it.id in heard })
    }

    /** [before] is the state [s] was made from: what was split then decides when a split is over. */
    private fun withStaleness(s: ConvoyState, before: ConvoyState = s): ConvoyState {
        val now = clock()
        val heard = lastHeard.value
        val stale = heard.filterValues { now - it > maxOf(staleAfterMs, SendPacer.crowdMs(s.cars.size) * 3) }.keys
        // Once on the road, a car whose phone has never reported can't be placed, so it isn't judged.
        val neverHeard = if (s.isGathering) emptySet() else s.cars.map { it.id }.filterNot { it in heard }.toSet()
        val minutes = stale.associateWith { ((now - heard.getValue(it)) / 60_000).toInt() }
        return s.copy(
            cars = s.cars.map { byNow(it, s.route, now) },
            signalLostIds = stale + neverHeard,
            brokenBefore = before.brokenNow,
            lastSeenMinutes = minutes,
            slowCarIds = SlowTraffic.slowIds(slowWatch.value, now),
        )
    }

    /**
     * Where [car] should be by now. The others' positions are up to several seconds old and yours is
     * fresh: at 80 km/h that's 100 m, enough to put the car in front of you behind you and to make every
     * gap look wrong. So each carries on at its last speed for [CARRY_ON_MS] at most. Only a position of
     * its own can bring a car to the finish.
     */
    private fun byNow(car: Car, route: Route, now: Long): Car {
        val pace = car.pace ?: return car
        val last = placed.value[car.id] ?: return car
        val seconds = (now - last.at).coerceIn(0, CARRY_ON_MS) / 1000.0
        val meters = last.meters + pace * seconds
        return car.copy(metersAlongRoute = if (pace < 0) meters.coerceAtLeast(0.0) else meters.coerceAtMost(route.lengthMeters - 1).coerceAtLeast(last.meters))
    }

    private data class Placed(val meters: Double, val at: Long, val back: Boolean)

    private fun carIdOf(rsvp: Rsvp) = rsvp.userId.ifEmpty { rsvp.driver }

    companion object {
        /** How often a phone asks the backend whether the convoy has ended. */
        const val END_CHECK_MS = 60_000L
        /** While gathering, your position is shared only this close to the meeting point (or on the route). */
        const val GATHER_SHARE_METERS = 2_000.0
        /** How often an unknown car may make this phone ask the backend for the meet's latest Going list. */
        const val ROSTER_ASK_MS = 30_000L
        /** Messages from unknown cars kept while the Going list is asked again. */
        const val MAX_WAITING_MESSAGES = 20
        /** How often your car's look is sent again, for anyone who joined the channel late. */
        const val LOOK_RESEND_MS = 120_000L
        /** Slower than this and this close to the last fix, a car is standing still. */
        private const val PARKED_KMH = 2.0
        private const val PARKED_METERS = 10.0
        /** Above this speed when the fixes stopped, a car is in a tunnel, not parked: no heartbeat. */
        const val HEARTBEAT_MAX_KMH = 10.0
        /** Once driving, your position is shared up to this far off the route (a detour); further, you've left the drive. */
        const val MAX_SHARE_OFF_ROUTE_METERS = 20_000.0
        /** A position this much older than the last one didn't just arrive late. */
        private const val LATE_POSITION_MS = 30_000L
        /** A little longer than a car in a convoy of 20 takes to say where it is. */
        private const val CARRY_ON_MS = 8_000L
        /** Less than this further back than its last position is the GPS wandering, not a car driving the other way. */
        private const val BACK_METERS = 2.0
        private const val JUMP_METERS = 100.0
        /** How long nothing gets through before it's called no signal. */
        const val OFFLINE_AFTER_MS = 8_000L
        /** How long positions from a car that left are dropped (ones still on the way when it left). */
        const val LEFT_IGNORE_MS = 30_000L
        /** Longer than two phones' clocks are likely to differ. */
        const val LATE_CALL_MS = 3 * 60_000L
    }
}
