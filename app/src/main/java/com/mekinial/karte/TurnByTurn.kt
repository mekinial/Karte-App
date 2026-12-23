package com.mekinial.karte

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.util.Log
import com.mekinial.karte.core.ConvoySession
import com.mekinial.karte.core.LatLng
import com.mekinial.karte.core.LocationNotice
import com.mekinial.karte.core.NavPoint
import com.mekinial.karte.core.RouteStart
import com.mekinial.karte.core.Turn
import com.mekinial.karte.core.TurnByTurnText
import com.stadiamaps.ferrostar.core.AndroidTtsObserver
import com.stadiamaps.ferrostar.core.CorrectiveAction
import com.stadiamaps.ferrostar.core.FerrostarCore
import com.stadiamaps.ferrostar.core.NavigationState
import com.stadiamaps.ferrostar.core.RouteDeviationHandler
import com.stadiamaps.ferrostar.core.SpokenInstructionObserver
import com.stadiamaps.ferrostar.core.http.OkHttpClientProvider.Companion.toOkHttpClientProvider
import com.stadiamaps.ferrostar.core.location.NavigationLocationProviding
import com.stadiamaps.ferrostar.core.location.toAndroidLocation
import com.stadiamaps.ferrostar.core.location.toUserLocation
import com.stadiamaps.ferrostar.core.withJsonOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import uniffi.ferrostar.CourseFiltering
import uniffi.ferrostar.DeviationKind
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.NavigationControllerConfig
import uniffi.ferrostar.RouteDeviation
import uniffi.ferrostar.RouteDeviationTracking
import uniffi.ferrostar.SpokenInstruction
import uniffi.ferrostar.TripState
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointAdvanceMode
import uniffi.ferrostar.WaypointKind
import uniffi.ferrostar.WellKnownRouteProvider
import uniffi.ferrostar.stepAdvanceDistanceEntryAndExit
import uniffi.ferrostar.stepAdvanceDistanceToEndOfStep
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * In-app turn-by-turn directions with spoken instructions, using Ferrostar (open source, BSD).
 * Routes come from Valhalla. The Waze and Google Maps buttons stay as the other way to navigate.
 *
 * Only the places to drive to and your own position are sent to the routing server, and only
 * while you are navigating.
 */
object TurnByTurn {
    /**
     * FOSSGIS's public Valhalla server: free and needs no account, but it is a shared community
     * service meant for light use. Before release, switch to your own Valhalla or a hosted one.
     */
    private const val VALHALLA_URL = "https://valhalla1.openstreetmap.de/route"
    private const val TAG = "TurnByTurn"

    /** How old the last fix may be to start directions from it. */
    private val FRESH_FIX: Duration = Duration.ofSeconds(30)

    /** How long to wait for a fresh fix before using an older one, and for any fix at all. */
    private const val FRESH_WAIT_MS = 8_000L
    private const val FIRST_FIX_WAIT_MS = 20_000L

    /** What the screen shows while navigating. */
    data class Guidance(
        val active: Boolean = false,
        val loading: Boolean = false,
        /** "Turn right onto Raffles Avenue". */
        val instruction: String = "",
        /** The road after, when the next turn comes quickly. */
        val then: String? = null,
        /** An arrow for the next turn. */
        val turn: Turn = Turn.STRAIGHT,
        /** "350 m" to the next turn. */
        val distanceToTurn: String = "",
        val metersToTurn: Double? = null,
        /** "12.4 km · 18 min" to go. */
        val remaining: String = "",
        val metersLeft: Double? = null,
        val secondsLeft: Double? = null,
        /** Where the directions lead, for the map. */
        val line: List<LatLng> = emptyList(),
        /** Your position on the road, and the way you're heading. */
        val me: LatLng? = null,
        val heading: Double? = null,
        val rerouting: Boolean = false,
        val arrived: Boolean = false,
        val problem: String? = null,
        val muted: Boolean = false,
        /** Where the directions lead ("Woodlands waterfront"), for the notification. */
        val to: String = "",
    ) {
        /** Directions are on (or loading), so GPS fixes must keep coming with the screen off. */
        val needsLocation: Boolean get() = LocationNotice.directionsNeedLocation(active, arrived, problem)
        val arrow: String get() = turn.arrow

        /** There's a next turn to show. */
        val hasTurn: Boolean get() = needsLocation && !loading && instruction.isNotBlank()
    }

    private val _guidance = MutableStateFlow(Guidance())
    val guidance: StateFlow<Guidance> = _guidance.asStateFlow()

    /**
     * Everything that writes [guidance] runs on the main thread, in order. [session] goes up with each
     * start and stop, so a result from directions already stopped (a slow route request) is dropped.
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var session = 0
    /** The places the running directions drive through, in order, with their names. */
    private var targets: List<NavPoint> = emptyList()
    private var job: Job? = null
    private var stateJob: Job? = null
    private var endJob: Job? = null
    private var arrivedJob: Job? = null
    private var core: FerrostarCore? = null
    private val start = RouteStart()
    private var location: SystemLocation? = null
    private var speech: AndroidTtsObserver? = null

    private fun core(context: Context): FerrostarCore {
        core?.let { return it }
        val app = context.applicationContext
        val provider = SystemLocation(app).also { location = it }
        val http = OkHttpClient.Builder()
            .callTimeout(20, TimeUnit.SECONDS)
            // The public server asks apps to say who they are.
            .addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("User-Agent", "Karte/0.1 (convoy app, development)").build()) }
            .build()
            .toOkHttpClientProvider()
        val routes = WellKnownRouteProvider.Valhalla(VALHALLA_URL, "auto", null)
            .withJsonOptions(mapOf("units" to "kilometers", "language" to "en-GB"))
        val config = NavigationControllerConfig(
            WaypointAdvanceMode.WaypointWithinRange(100.0),
            stepAdvanceDistanceEntryAndExit(30u, 5u, 32u),
            stepAdvanceDistanceToEndOfStep(10u, 32u),
            RouteDeviationTracking.StaticThreshold(15u, 50.0),
            CourseFiltering.SNAP_TO_ROUTE,
        )
        return FerrostarCore(routes, http, provider, config).also {
            // A new route only when you've left the route altogether, as before Ferrostar 0.61. Being on
            // a later part of the same route (a shortcut, or GPS jumping ahead) keeps it: the shared
            // public routing server is meant for light use.
            it.deviationHandler = RouteDeviationHandler { _, deviation, waypoints ->
                if (deviation is DeviationKind.CompletelyOffRoute && start.wantsNewRoute()) CorrectiveAction.GetNewRoutes(waypoints) else CorrectiveAction.DoNothing
            }
            core = it
        }
    }

    /**
     * Directions through [targets] in order (the next stop, the ones after, then the finish), to the
     * place named [to]. Call it while the app is on screen: it starts [LocationShareService], which
     * keeps GPS fixes and spoken directions coming with the screen off. That service sends your
     * position to the convoy only while [ConvoySession.wantsLocation]; for a watcher it stays here.
     */
    fun start(context: Context, targets: List<NavPoint>, to: String) {
        if (targets.isEmpty()) return
        val core = core(context)
        job?.cancel()
        stateJob?.cancel()
        arrivedJob?.cancel()
        arrivedJob = null
        val mine = ++session
        start.begin()
        this.targets = targets
        _guidance.value = Guidance(active = true, loading = true, muted = _guidance.value.muted, to = to)
        LocationShareService.start(context)
        // Directions end with the convoy, also with the screen off (the convoy screen isn't watching then).
        endJob?.cancel()
        endJob = scope.launch {
            // One that was already over (directions to your next meet, from the car) doesn't count.
            ConvoySession.state.dropWhile { it.isEnded }.first { it.isEnded && it.startProblem == null }
            stop()
        }
        job = scope.launch {
            try {
                val here = firstFix() ?: run {
                    fail(mine, "Waiting for your location. Check location is on, then try again.")
                    return@launch
                }
                // Pass-through points shape a scenic route: driven through, never announced as an arrival.
                val waypoints = targets.map {
                    Waypoint(GeographicCoordinate(it.location.lat, it.location.lng), if (it.passThrough) WaypointKind.VIA else WaypointKind.BREAK)
                }
                val route = withContext(Dispatchers.IO) { core.getRoutes(here, waypoints) }.firstOrNull() ?: run {
                    fail(mine, "No road route found. Try Waze or Google Maps.")
                    return@launch
                }
                if (mine != session) return@launch
                val voice = speech ?: AndroidTtsObserver(context.applicationContext).also {
                    it.start()
                    speech = it
                }
                voice.setMuted(_guidance.value.muted)
                core.spokenInstructionObserver = CleanSpeech(voice, context.applicationContext)
                core.startNavigation(route)
                stateJob?.cancel()
                stateJob = scope.launch { core.state.collect { show(mine, it) } }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // stopped while loading: show nothing
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't start directions", e)
                fail(mine, "Couldn't get directions (no internet?). Try Waze or Google Maps.")
            }
        }
    }

    /** Call on the main thread (the screen, the notification's service and the jobs here all do). */
    fun stop() {
        session++
        job?.cancel()
        stateJob?.cancel()
        endJob?.cancel()
        arrivedJob?.cancel()
        arrivedJob = null
        core?.stopNavigation()
        speech?.stopAndClearQueue()
        _guidance.value = Guidance(muted = _guidance.value.muted)
    }

    /** The screens showing the directions: the phone's convoy screen, and the car's. */
    private val viewers = HashSet<Viewer>()

    enum class Viewer { PHONE, CAR }

    fun shownOn(viewer: Viewer) {
        viewers += viewer
    }

    /** Directions end when the last screen showing them is gone, so leaving the phone's doesn't stop the car's. */
    fun goneFrom(viewer: Viewer) {
        viewers -= viewer
        if (viewers.isEmpty()) stop()
    }

    fun setMuted(muted: Boolean) {
        speech?.setMuted(muted)
        _guidance.value = _guidance.value.copy(muted = muted)
    }

    private fun fail(mine: Int, problem: String) {
        if (mine != session) return
        _guidance.value = _guidance.value.copy(loading = false, problem = problem)
    }

    /**
     * Your current position, waiting up to 20 seconds for the first GPS fix.
     *
     * A fix under 30 s old is used straight away: an old one would route from where you were. But a
     * phone parked at the meeting point may not get one quickly, and the phone's remembered fix may be
     * the only one it has. So after 8 seconds without a fresh fix, the newest fix the phone has is used,
     * whatever its age (as before). Only with no fix at all after 20 seconds does the card say it's
     * waiting for your location.
     */
    private suspend fun firstFix(): UserLocation? {
        val provider = location ?: return null
        provider.last?.takeIf(::isFresh)?.let { return it }
        return try {
            // No minimum distance here: a parked car doesn't move, and with Ferrostar's 5 m the phone
            // could hold back every fix after the first (which may be the stale remembered one).
            withTimeoutOrNull(FRESH_WAIT_MS) { provider.updates(minDistanceM = 0f).map { it.toUserLocation() }.first(::isFresh) }
                ?: provider.last
                ?: withTimeoutOrNull(FIRST_FIX_WAIT_MS - FRESH_WAIT_MS) { provider.updates(minDistanceM = 0f).first().toUserLocation() }
        } catch (e: SecurityException) {
            null // no location permission
        }
    }

    private fun isFresh(fix: UserLocation) = Duration.between(fix.timestamp, Instant.now()) < FRESH_FIX

    /**
     * The phone's GPS for directions, set up as Ferrostar's own system provider was before 0.49 (it
     * was replaced by one with other settings): the best provider on the phone, a fix at most every
     * 100 ms and only after moving 5 m, and the latest fix kept for the next start.
     * Directions only start once location is allowed (the convoy screen asks first).
     */
    private class SystemLocation(context: Context) : NavigationLocationProviding {
        private val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager

        /** The latest fix from any listener, as the old provider's lastLocation. */
        @Volatile
        var last: UserLocation? = null
            private set

        override suspend fun lastLocation(): Location? = last?.toAndroidLocation()

        // Every 100 ms at most, and only after moving 5 m, for navigating.
        override fun locationUpdates(intervalMillis: Long): Flow<Location> = updates(minDistanceM = 5.0f)

        @SuppressLint("MissingPermission")
        fun updates(minDistanceM: Float): Flow<Location> = callbackFlow {
            // An object, not a lambda: before Android 11 a lambda listener crashes when location is
            // switched off mid-drive (see LocationShareService).
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    last = location.toUserLocation()
                    trySend(location)
                }
                override fun onProviderEnabled(provider: String) = Unit
                override fun onProviderDisabled(provider: String) = Unit
                @Deprecated("Called only before Android 10")
                override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
            }
            manager.getLastKnownLocation(bestProvider())?.let { listener.onLocationChanged(it) }
            manager.requestLocationUpdates(bestProvider(), 100L, minDistanceM, listener, Looper.getMainLooper())
            awaitClose { manager.removeUpdates(listener) }
        }

        private fun bestProvider(): String {
            val providers = manager.getProviders(true).toSet()
            return when {
                android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
                    LocationManager.FUSED_PROVIDER in providers -> LocationManager.FUSED_PROVIDER
                LocationManager.GPS_PROVIDER in providers -> LocationManager.GPS_PROVIDER
                LocationManager.NETWORK_PROVIDER in providers -> LocationManager.NETWORK_PROVIDER
                else -> LocationManager.PASSIVE_PROVIDER
            }
        }
    }

    private fun show(mine: Int, state: NavigationState) {
        if (mine != session) return
        val muted = _guidance.value.muted
        var to = _guidance.value.to
        val line = state.routeGeometry.map { LatLng(it.lat, it.lng) }
        _guidance.value = when (val trip = state.tripState) {
            is TripState.Navigating -> {
                // Name the place the directions are heading for now (the next stop, then the finish),
                // so the notification says "Directions to <that place>", not the finish all along.
                // Taken from its place in the list (targets[size - remaining]), never guessed from distance.
                LocationNotice.currentTarget(targets, trip.remainingWaypoints.size)?.let { to = it }
                val visual = trip.visualInstruction
                val primary = visual?.primaryContent
                val step = trip.remainingSteps.firstOrNull()
                val road = primary?.text ?: step?.instruction
                val instruction = if (road == null) "Follow the route" else
                    TurnByTurnText.instruction(primary?.maneuverType?.name, primary?.maneuverModifier?.name, road)
                val snapped = trip.snappedUserLocation
                // Off the route altogether: the old step's turn no longer applies (Ferrostar stops giving
                // one), so say so until the new route comes.
                val offRoute = (trip.deviation as? RouteDeviation.Deviation)?.kind is DeviationKind.CompletelyOffRoute
                val fix = location?.last?.let { LatLng(it.coordinates.lat, it.coordinates.lng) }
                if (!offRoute && fix != null) start.onRoute(line, fix)
                val toStart = if (offRoute && fix != null) start.metersToStart(line, fix) else null
                val metersLeft = trip.progress.distanceRemaining
                val secondsLeft = trip.progress.durationRemaining
                val remaining = "${TurnByTurnText.distance(trip.progress.distanceRemaining)} · ${TurnByTurnText.duration(trip.progress.durationRemaining)}"
                val me = LatLng(snapped.coordinates.lat, snapped.coordinates.lng)
                val heading = snapped.courseOverGround?.degrees?.toDouble()
                if (toStart != null) Guidance(
                    active = true,
                    instruction = TurnByTurnText.TO_START,
                    turn = Turn.TO_START,
                    distanceToTurn = TurnByTurnText.distance(toStart),
                    metersToTurn = toStart,
                    remaining = remaining,
                    metersLeft = metersLeft,
                    secondsLeft = secondsLeft,
                    line = line,
                    me = me,
                    heading = heading,
                    muted = muted,
                    to = to,
                )
                else if (offRoute) Guidance(
                    active = true,
                    instruction = TurnByTurnText.OFF_ROUTE,
                    turn = Turn.OFF_ROUTE,
                    remaining = remaining,
                    metersLeft = metersLeft,
                    secondsLeft = secondsLeft,
                    line = line,
                    me = me,
                    heading = heading,
                    rerouting = true,
                    muted = muted,
                    to = to,
                )
                else Guidance(
                    active = true,
                    instruction = instruction,
                    then = visual?.secondaryContent?.text?.let(TurnByTurnText::clean)?.takeIf { it.isNotBlank() },
                    turn = Turn.of(primary?.maneuverType?.name, primary?.maneuverModifier?.name),
                    distanceToTurn = TurnByTurnText.distance(trip.progress.distanceToNextManeuver),
                    metersToTurn = trip.progress.distanceToNextManeuver,
                    remaining = remaining,
                    metersLeft = metersLeft,
                    secondsLeft = secondsLeft,
                    line = line,
                    me = me,
                    heading = heading,
                    rerouting = state.isCalculatingNewRoute,
                    muted = muted,
                    to = to,
                )
            }
            is TripState.Complete -> {
                // Arrived: the GPS (and the background service) stop a little later by themselves, so a
                // phone in a pocket isn't kept awake for hours. The card stays until then.
                if (arrivedJob == null) arrivedJob = scope.launch {
                    delay(LocationNotice.ARRIVED_STOP_MS)
                    if (mine == session) stop()
                }
                Guidance(active = true, arrived = true, instruction = "You've arrived", turn = Turn.ARRIVE, line = line, muted = muted, to = to)
            }
            is TripState.Idle -> _guidance.value
        }
    }

    /**
     * Speaks each instruction with one name per road (see [TurnByTurnText.clean]), and lowers music
     * or a podcast while it talks (instead of talking over it at full volume), as other sat-navs do.
     */
    private class CleanSpeech(private val voice: AndroidTtsObserver, context: Context) : SpokenInstructionObserver {
        private val audio = context.getSystemService(android.media.AudioManager::class.java)
        private val focus = android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .build()
        private val handler = android.os.Handler(android.os.Looper.getMainLooper())
        private val release = Runnable { audio?.abandonAudioFocusRequest(focus) }

        override fun onSpokenInstructionTrigger(spokenInstruction: SpokenInstruction) {
            val text = TurnByTurnText.clean(spokenInstruction.text)
            if (!voice.isMuted) {
                audio?.requestAudioFocus(focus)
                // Roughly how long it takes to say, then the music comes back up.
                handler.removeCallbacks(release)
                handler.postDelayed(release, 1_500L + text.length * 75L)
            }
            voice.onSpokenInstructionTrigger(spokenInstruction.copy(text = text))
        }

        override fun stopAndClearQueue() = voice.stopAndClearQueue()
        override fun setMuted(isMuted: Boolean) = voice.setMuted(isMuted)
        override val muteState get() = voice.muteState
        override val isMuted get() = voice.isMuted
    }
}
