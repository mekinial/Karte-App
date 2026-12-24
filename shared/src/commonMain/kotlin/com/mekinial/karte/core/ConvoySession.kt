package com.mekinial.karte.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.concurrent.Volatile

/**
 * The convoy the screens show: a live convoy with real drivers for meets from the backend,
 * or the simulated one for practice meets and when offline. The phone screen and the car
 * screens (Android Auto, CarPlay) all read this, so they always agree.
 */
object ConvoySession {
    private val _state = MutableStateFlow(ConvoySimulator.current())
    val state: StateFlow<ConvoyState> = _state

    private enum class Mode { DEMO, CONNECTING, LIVE }

    @Volatile private var mode = Mode.DEMO
    @Volatile private var live: LiveConvoy? = null
    @Volatile private var liveId: String? = null
    @Volatile private var channel: SupabaseConvoyBackend? = null
    @Volatile private var following: Job? = null
    // The meet whose convoy you started; null until Start convoy (the practice convoy at launch isn't one).
    @Volatile private var runningMeetId: String? = null
    @Volatile private var ticker: Job? = null
    private val started = MutableStateFlow(false)
    /** Counts Start and End taps, so a slow join that was replaced or cancelled is thrown away. */
    private val attempt = MutableStateFlow(0)
    private val trip = TripRecorder { Clock.System.now().toEpochMilliseconds() }
    private val attendance = AttendanceTracker()
    /** What's known of the road for the last route asked about, filled in as the answers come. */
    @Volatile private var road: RoadFacts? = null
    @Volatile private var myFix: MyFix? = null

    /** True while showing a convoy with real drivers. */
    val isLive: Boolean get() = mode != Mode.DEMO

    /**
     * Whether this phone should be sharing its location now: while joining a live convoy, and while
     * your car is in a convoy that hasn't ended. Both phones start and stop location sharing from this.
     */
    fun wantsLocation(): Boolean = wasStarted() && (mode == Mode.CONNECTING || _state.value.let { it.myCarId != null && !it.isEnded })

    /** True while the convoy you started for [meetId] is running: its page then offers a way back instead of a restart. */
    fun isRunning(meetId: String): Boolean = runningMeetId == meetId && !_state.value.isEnded

    /**
     * False until a convoy (live or practice) has been started since the app opened. Until then the state
     * is only the practice convoy standing by: nothing in it is worth a warning.
     */
    fun wasStarted(): Boolean = runningMeetId != null

    /** The meet whose convoy was started last, to tell one convoy from the next. */
    fun startedMeetId(): String? = runningMeetId

    /** True while a practice convoy you started is running. */
    fun isPractice(): Boolean = isAnyRunning() && mode == Mode.DEMO

    /** True while a convoy you started is running, so the meet list can offer a way back to it. */
    fun isAnyRunning(): Boolean = runningMeetId != null && !_state.value.isEnded

    /**
     * The meet whose live convoy was still sharing your location when the app was closed (swiped
     * away, or ended by the phone to save battery), within the last [Interrupted.KEEP_MS]; null when
     * there's none, or it's running now. The meet list offers the way back to it.
     */
    fun interruptedMeetId(): String? =
        if (isAnyRunning() || mode != Mode.DEMO) null else Interrupted.meetId(Clock.System.now().toEpochMilliseconds())

    /** The driver doesn't want to go back to the interrupted convoy. */
    fun dismissInterrupted() = Interrupted.forget()

    /** The latest state. Swift reads this instead of the StateFlow. */
    fun current(): ConvoyState = _state.value

    /** Makes sure something is showing: the practice convoy, if no convoy has been started. */
    fun start() {
        if (!started.compareAndSet(expect = false, update = true)) return
        if (mode == Mode.DEMO) {
            ConvoySimulator.start()
            follow(ConvoySimulator.state)
            fetchRoad(ConvoySimulator.current().route)
        }
    }

    /** Starts (or joins) [meet]'s convoy, live when the meet is from the backend. */
    fun startConvoy(meet: Meet) {
        started.value = true
        runningMeetId = meet.id
        following?.cancel() // before the reset, so a late update from the old convoy can't land in the new trip
        trip.reset()
        attendance.reset()
        val mine = attempt.value + 1
        attempt.value = mine
        leaveLive()
        myFix = null
        fetchRoad(meet.route)
        if (meet.savedCopy) {
            // A real meet with no connection: never a simulated convoy of real drivers.
            mode = Mode.DEMO
            _state.value = placeholder(meet, ConvoyPhase.ENDED, "Couldn't join the live convoy: no connection")
            return
        }
        val cloud = MeetStore.cloud
        if (meet.demo || cloud == null || !MeetStore.account.value.online) {
            mode = Mode.DEMO
            ConvoySimulator.startConvoy(meet)
            follow(ConvoySimulator.state)
            return
        }
        mode = Mode.CONNECTING
        following?.cancel()
        _state.value = placeholder(meet, ConvoyPhase.GATHERING, "Joining the convoy…")
        sharedScope.launch {
            try {
                // Use the latest answers, so everyone going is counted at the meeting point.
                val latest = cloud.meet(meet.id) ?: meet
                val id = cloud.startConvoy(meet.id)
                val backend = cloud.joinConvoy(id)
                val convoy = LiveConvoy(
                    convoyId = id,
                    meet = latest,
                    backend = backend,
                    scope = sharedScope,
                    clock = { Clock.System.now().toEpochMilliseconds() },
                    myCarId = cloud.userId,
                    myName = MeetStore.myName(),
                    leaderCarId = latest.organiserId.ifEmpty { null },
                    startPhase = ConvoyPhase.GATHERING,
                    maxGapSeconds = 90.0,
                    endInBackend = { cloud.endConvoy(id) },
                    isEndedInBackend = { cloud.convoyEnded(id) },
                    latestGoing = { cloud.meet(meet.id)?.going.orEmpty() },
                    myLook = MyCarLook.current(),
                )
                // Installed on the main thread, where Start and End taps run, so they can't interleave.
                val kept = withContext(Dispatchers.Main) {
                    // Gone stale: the driver left, or started another convoy, while this one connected.
                    if (mine != attempt.value || mode != Mode.CONNECTING) return@withContext false
                    live = convoy
                    Interrupted.remember(meet.id, Clock.System.now().toEpochMilliseconds())
                    liveId = id
                    channel = backend
                    convoy.start()
                    follow(convoy.state)
                    ticker = sharedScope.launch {
                        val arrival = ArrivalStop()
                        while (isActive) {
                            delay(5_000)
                            convoy.refresh()
                            // Offline the refresh fails; it's tried again on the next tick.
                            MeetStore.cloud?.let { runCatching { it.keepSignInFresh() } }
                            // The drive is over and End was never tapped: stop sharing by itself.
                            if (arrival.due(convoy.state.value, Clock.System.now().toEpochMilliseconds())) {
                                withContext(Dispatchers.Main) { if (live === convoy) endConvoy() }
                            }
                        }
                    }
                    mode = Mode.LIVE
                    true
                }
                if (!kept) runCatching { backend.leave() }
            } catch (e: Throwable) {
                if (mine != attempt.value) return@launch
                mode = Mode.DEMO
                _state.value = placeholder(meet, ConvoyPhase.ENDED, "Couldn't join the live convoy: ${plain(e)}")
            }
        }
    }

    /** Feeds a GPS fix to the convoy. Returns false when it isn't used (see [LiveConvoy.updateMyPosition]). */
    fun updateMyPosition(position: LatLng): Boolean = updateMyFix(position, -1.0, 0)

    /**
     * Feeds a GPS fix with the speed the phone's GPS measured, in km/h (negative when it has none),
     * [ageMs] ago.
     * Returns false when it isn't used (see [LiveConvoy.updateMyPosition]).
     */
    fun updateMyFix(position: LatLng, gpsSpeedKmh: Double, ageMs: Long): Boolean {
        val s = _state.value
        if (s.phase == ConvoyPhase.DRIVING) {
            val off = s.route.projectNear(position, s.myCar?.metersAlongRoute).metersOffRoute
            myFix = MyFix(off, gpsSpeedKmh.takeIf { it >= 0.0 }, Clock.System.now().toEpochMilliseconds() - ageMs.coerceAtLeast(0))
        }
        return when (mode) {
            Mode.LIVE -> live?.updateMyPosition(position, gpsSpeedKmh.takeIf { it >= 0.0 }, ageMs) ?: false
            Mode.CONNECTING -> false
            Mode.DEMO -> ConvoySimulator.updateMyPosition(position)
        }
    }

    /**
     * How often the phone's GPS should give a fix right now (ms): slower while gathering or
     * stopped, to save battery. The location code asks again whenever the convoy changes.
     */
    fun gpsIntervalMs(): Long = when (mode) {
        Mode.LIVE -> live?.let { SendPacer.gpsIntervalMs(it.state.value, it.mySpeedKmh) } ?: 2_000L
        else -> 2_000L
    }

    fun sendQuickCall(text: String) {
        live?.takeIf { mode == Mode.LIVE }?.sendQuickCall(text)
            ?: ConvoySimulator.sendQuickCall(MeetStore.myName(), text)
    }

    /** Reports police, a hazard… where your car is, to this convoy only. */
    fun report(kind: ReportKind) {
        live?.takeIf { mode == Mode.LIVE }?.report(kind)
            ?: ConvoySimulator.report(MeetStore.myName(), kind)
    }

    fun setOff() {
        live?.takeIf { mode == Mode.LIVE }?.setOff() ?: ConvoySimulator.setOff()
    }

    /** Stops sharing your location. A leader's End ends the convoy for everyone. */
    fun endConvoy() {
        val convoy = live
        if (mode == Mode.LIVE && convoy != null) {
            Interrupted.forget()
            noteAttendance(convoy.state.value) // the last stretch to the finish counts
            val forEveryone = convoy.end()
            val backend = channel
            val shown = attempt.value
            val convoyId = liveId
            sharedScope.launch {
                // The leader.s LiveConvoy ends it in the backend, then tells everyone; wait for that to go out.
                if (forEveryone) withTimeoutOrNull(15_000) { convoy.awaitEnd() } else delay(500)
                convoy.stop()
                runCatching { backend?.leave() }
                if (forEveryone && !convoy.endedForEveryone) {
                    if (shown == attempt.value) {
                        val s = _state.value
                        _state.value = s.copy(messages = (listOf(END_FAILED) + s.messages).take(5))
                    }
                    // Keep trying while the app is open: once it's ended in the backend, every phone still in
                    // the convoy notices within a minute (they ask now and then) and stops sharing.
                    val cloud = MeetStore.cloud
                    if (convoyId != null && cloud != null) retryEnd(cloud, convoyId)
                }
            }
            ticker?.cancel()
            live = null
            channel = null
            liveId = null
            mode = Mode.DEMO
            // Keep showing the ended state rather than jumping back to the practice convoy.
            following?.cancel()
            _state.value = trip.record(convoy.state.value)
        } else if (mode == Mode.CONNECTING) {
            attempt.value = attempt.value + 1 // the join still under way is dropped when it finishes
            mode = Mode.DEMO
            _state.value = trip.record(_state.value.copy(phase = ConvoyPhase.ENDED))
        } else {
            ConvoySimulator.endConvoy()
        }
    }

    /** Watches every new state, on a background thread. For Swift. */
    fun watch(onChange: (ConvoyState) -> Unit): Watcher =
        Watcher(sharedScope.launch { state.collect { onChange(it) } })

    /**
     * Asks once per route for its speed limits, cameras, petrol stations and rest stops; they're added
     * to the state as they come in. Tried again a little later on a weak signal.
     */
    private fun fetchRoad(route: Route) {
        if (road?.points == route.points) return
        road = RoadCache.load(route.points, Clock.System.now().toEpochMilliseconds()) ?: RoadFacts(route.points)
        if (road?.complete == true) return // asked in the last two weeks, or saved for offline
        // One thread, so the two answers never overwrite each other.
        sharedScope.launch(Dispatchers.Default.limitedParallelism(1)) {
            for (wait in ROAD_TRIES_MS) {
                delay(wait)
                val known = road?.takeIf { it.points == route.points } ?: return@launch // another route since
                val now = askForRoad(known) {
                    if (road?.points == route.points) {
                        road = it
                        _state.value = withRoad(_state.value)
                    }
                }
                if (now.complete) return@launch
            }
        }
    }

    /**
     * Asks for what isn't in [known] yet, both servers at the same time: one that's slow doesn't hold up
     * the other's answer. Each answer is kept on the phone and passed to [onAnswer] with the rest.
     */
    private suspend fun askForRoad(known: RoadFacts, onAnswer: (RoadFacts) -> Unit = {}): RoadFacts {
        val route = Route(known.points)
        var facts = known
        fun show(roads: List<RoadSection>?, places: String?) {
            // Which stops can be reached depends on the road, so they're worked out again when it's known.
            facts = RoadFacts(
                route.points, roads,
                cameras = places?.let { SpeedCameras.parse(it, route) } ?: facts.cameras,
                stops = places?.let { RoadStops.parse(it, route, roads.orEmpty()) } ?: facts.stops,
                places = places,
            )
            // Stops picked without knowing the road are only good for now: they're asked for again next time.
            val sure = if (roads == null) RoadFacts(route.points, null, facts.cameras, null) else facts
            RoadCache.save(sure, Clock.System.now().toEpochMilliseconds())
            onAnswer(facts)
        }
        coroutineScope {
            if (known.roads == null) launch { RoadSections.fetch(route)?.let { show(it, facts.places) } }
            if (known.places == null) launch { RoadPlaces.fetch(route)?.takeIf { RoadStops.parse(it, route, emptyList()) != null }?.let { show(facts.roads, it) } }
        }
        return facts
    }

    /**
     * For "Save map for offline": the speed limits, cameras and stops along [route] are kept on this phone
     * too. False when a server didn't answer; the convoy then asks again when it starts.
     */
    suspend fun keepRoad(route: Route): Boolean = withContext(Dispatchers.Default.limitedParallelism(1)) {
        val known = RoadCache.load(route.points, Clock.System.now().toEpochMilliseconds()) ?: RoadFacts(route.points)
        known.complete || askForRoad(known).complete
    }

    /** Adds what only this phone knows: the road along the route, and your own GPS. */
    private fun withRoad(s: ConvoyState): ConvoyState {
        val r = road?.takeIf { it.points == s.route.points }
        // A phone that stands still may get no new position; one that was moving has lost the GPS (a tunnel).
        val fix = myFix?.takeIf { s.myPositionFromGps && ((it.speedKmh ?: 0.0) < SendPacer.STOPPED_KMH || Clock.System.now().toEpochMilliseconds() - it.atEpochMs < FIX_FRESH_MS) }
        val fromGps = s.myPositionFromGps
        if (r == null && fix == s.myFix) return s
        return s.copy(
            cameras = r?.cameras ?: s.cameras, roads = r?.roads ?: s.roads, roadStops = r?.stops ?: s.roadStops,
            myFix = if (fromGps) fix else null,
        )
    }

    private fun follow(source: StateFlow<ConvoyState>) {
        following?.cancel()
        _state.value = trip.record(withRoad(source.value))
        following = sharedScope.launch {
            source.collect {
                // However it ended (End here, the organiser, the car screen), there's nothing to resume.
                if (it.isEnded && mode != Mode.DEMO) Interrupted.forget()
                _state.value = trip.record(withRoad(it))
                noteAttendance(it)
            }
        }
    }

    /**
     * Records your drive for the organiser's Past drives: once you're driving with a live convoy,
     * and when you reach the finish. Retried a few times on a weak signal.
     */
    private fun noteAttendance(s: ConvoyState) {
        val id = liveId ?: return // practice convoys aren't recorded
        val cloud = MeetStore.cloud ?: return
        for (step in attendance.steps(s)) {
            sharedScope.launch {
                repeat(5) { tries ->
                    if (runCatching { cloud.recordAttendance(id, step == AttendanceTracker.Step.ARRIVED) }.isSuccess) return@launch
                    delay(15_000L * (tries + 1))
                }
            }
        }
    }

    private fun leaveLive() {
        val convoy = live ?: return
        convoy.stop()
        ticker?.cancel()
        val backend = channel
        sharedScope.launch { runCatching { backend?.leave() } }
        live = null
        channel = null
        liveId = null
    }

    /** Ends [convoyId] in the backend, trying again every [END_RETRY_MS] for up to [END_RETRY_FOR_MS]. */
    private suspend fun retryEnd(cloud: Cloud, convoyId: String) {
        val tries = (END_RETRY_FOR_MS / END_RETRY_MS).toInt()
        repeat(tries) {
            delay(END_RETRY_MS)
            if (runCatching { cloud.endConvoy(convoyId) }.isSuccess) return
        }
    }

    private val ROAD_TRIES_MS = listOf(0L, 10_000L, 60_000L, 180_000L, 300_000L, 600_000L, 900_000L, 1_800_000L)
    /** Your speed is shown for this long after the GPS last gave it. */
    private const val FIX_FRESH_MS = 6_000L
    private const val END_RETRY_MS = 30_000L
    private const val END_RETRY_FOR_MS = 2 * 60 * 60_000L

    /** Shown to the organiser when End couldn't reach the others. */
    const val END_FAILED = "No signal: the others weren't told the convoy ended yet. Karte keeps trying while it's open"

    private fun placeholder(meet: Meet, phase: ConvoyPhase, note: String) = ConvoyState(
        route = meet.route,
        cars = emptyList(),
        maxGapMeters = 600.0,
        messages = listOf(note),
        title = meet.title,
        destinationName = meet.destination.name,
        phase = phase,
        meetingPointName = meet.meetingPoint.name,
        stops = meet.stops,
        via = meet.via,
    )
}
