package com.mekinial.karte.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Runs the convoy for a meet. The other cars are simulated so the apps work with no backend;
 * your own car follows the phone's GPS when you are near the route, and is simulated otherwise.
 *
 * A convoy started from a meet begins by gathering: cars turn up at the meeting point one by one
 * and are counted. It sets off when everyone is there or when someone taps Set off. One car gets
 * stuck at lights for a while so the split alert fires, and a short drill shows the sudden-stop
 * and slowdown warnings (see drillStep). End convoy stops everything, including
 * your location.
 *
 * Replace the simulated cars with [LiveConvoy] once there is a backend (docs/BACKEND.md).
 * The phone screen and the car screen both read the same state, so they stay in step.
 */
object ConvoySimulator {
    /** The name this phone's driver uses in RSVPs until there are accounts. */
    const val ME = "You"
    const val MY_CAR_ID = "me"

    /** A GPS fix further than this from the route is ignored (wrong place, or a bad fix). */
    const val MAX_METERS_OFF_ROUTE = 1000.0

    private const val MAX_GAP_METERS = 600.0
    private val DEMO_PAINTS = listOf(CarPaint.RED, CarPaint.WHITE, CarPaint.BLUE, CarPaint.YELLOW, CarPaint.BLACK, CarPaint.SILVER, CarPaint.ORANGE, CarPaint.GREEN)
    private const val MAX_GAP_SECONDS = 90.0
    private const val SPEED_UP = 4.0 // run the demo 4x faster than real time
    private const val CAR_SPACING_METERS = 80.0
    private const val SECONDS_BETWEEN_ARRIVALS = 2
    private const val DRILL_AT_METERS = 2500.0
    private const val DEMO_CALL_AT_METERS = 8000.0

    // The demo shown on the car screens before anyone opens a meet: already on the road.
    private val _state = MutableStateFlow(departed(stateFor(SampleMeets.sundayRun(0), ConvoyPhase.DRIVING)))
    val state: StateFlow<ConvoyState> = _state

    private val ticking = MutableStateFlow(false)
    private val tick = MutableStateFlow(0)
    private val demoReported = MutableStateFlow(false)
    private val demoCalled = MutableStateFlow(false)
    // When each simulated car started going slow, in simulated ms (see SlowTraffic).
    private val slowWatch = MutableStateFlow(SlowTraffic.Watch())
    // The road-warning drill (see withDrill): which car, and ticks since it began (-1: not yet).
    private val drillCarId = MutableStateFlow<String?>(null)
    private val drillTick = MutableStateFlow(-1)

    /** The latest state. Swift reads this instead of the StateFlow. */
    fun current(): ConvoyState = _state.value

    /** Makes sure the convoy is moving. */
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

    /** Starts a fresh convoy for [meet], with everyone who said they're going, gathering at the meeting point. */
    fun startConvoy(meet: Meet) {
        demoReported.value = false
        demoCalled.value = false
        slowWatch.value = SlowTraffic.Watch()
        drillCarId.value = null
        drillTick.value = -1
        tick.value = 0
        _state.value = stateFor(meet, ConvoyPhase.GATHERING)
        start()
    }

    /** Leaves the meeting point now, even if not everyone is there. */
    fun setOff() {
        _state.update { s ->
            if (!s.isGathering) return@update s
            val missing = s.cars.size - s.checkedInIds.size
            val note = if (missing == 0) "Everyone's here, setting off" else "Setting off without ${cars(missing)}"
            val without = settingOffWithout(s.cars.filter { it.id !in s.checkedInIds && it.id != s.myCarId }.map { it.driver })
            departed(s).copy(
                messages = (listOf(note) + s.messages).take(5),
                calls = if (without != null) ConvoyCall.add(s.calls, ConvoyCall("", "", without, now())) else s.calls,
            )
        }
    }

    /** Ends the convoy: nothing moves, and your location is no longer used. */
    fun endConvoy() {
        _state.update { it.copy(phase = ConvoyPhase.ENDED, myPositionFromGps = false, messages = emptyList(), calls = emptyList()) }
    }

    /**
     * Places your car from a GPS fix. Returns false (and changes nothing) when you are not
     * in this convoy, it has ended, or you are too far from the route; your car is then simulated.
     * While gathering, a fix at the meeting point checks you in.
     */
    fun updateMyPosition(position: LatLng): Boolean {
        val s = _state.value
        if (s.myCarId == null || s.isEnded) return false
        if (s.isGathering) {
            val here = CheckIn.isAt(s.route.start, position)
            _state.update { if (here) it.copy(checkedInIds = it.checkedInIds + MY_CAR_ID, myPositionFromGps = true) else it }
            return here
        }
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

    fun sendQuickCall(from: String, text: String) {
        _state.update { it.copy(messages = (listOf("$from: $text") + it.messages).take(5)) }
    }

    /**
     * Reports police, a hazard… where your car is. In practice, when you're only watching, it's
     * placed at the leader's car so the feature can still be tried.
     */
    fun report(from: String, kind: ReportKind) {
        _state.update { s ->
            if (s.phase != ConvoyPhase.DRIVING) return@update s
            val at = (s.myCar ?: s.carsInOrder.firstOrNull())?.metersAlongRoute ?: return@update s
            s.copy(
                reports = RoadReports.add(s.reports, RoadReport(kind, from, at, now())),
                messages = (listOf("$from: ${kind.emoji} ${kind.label} reported") + s.messages).take(5),
            )
        }
    }

    /**
     * About 1.5 km into the drive the leader "reports" a hazard 1.5 km ahead of your car (or of the
     * last car, when you're watching), so a practice drive shows the pin and the warning in time to
     * read them; at practice speed a report right behind the leader would be passed in seconds.
     * Real reports are always where the reporting car was. Once per drive.
     */
    private fun withDemoReport(s: ConvoyState): ConvoyState {
        if (demoReported.value) return s
        val leader = s.carsInOrder.firstOrNull() ?: return s
        if (leader.metersAlongRoute < 1500) return s
        val behind = (s.myCar ?: s.carsInOrder.last()).metersAlongRoute
        val at = behind + 1500
        if (at > s.route.lengthMeters - 500) return s
        demoReported.value = true
        val name = leader.driver.removeSuffix(" (leader)")
        return s.copy(
            reports = RoadReports.add(s.reports, RoadReport(ReportKind.HAZARD, name, at, now())),
            messages = (listOf("$name: ${ReportKind.HAZARD.emoji} ${ReportKind.HAZARD.label} reported") + s.messages).take(5),
        )
    }

    /**
     * Once per drive, [DEMO_CALL_AT_METERS] in, the last car that isn't yours asks for fuel, so a
     * practice drive shows how a call from another driver looks and sounds.
     */
    private fun withDemoCall(s: ConvoyState): ConvoyState {
        if (demoCalled.value) return s
        val car = s.carsInOrder.lastOrNull { it.id != s.myCarId } ?: return s
        if (s.cars.size < 2 || car.metersAlongRoute < DEMO_CALL_AT_METERS) return s
        demoCalled.value = true
        val name = DriveNotes.shortName(car.driver)
        return s.copy(
            messages = (listOf("$name: Need fuel") + s.messages).take(5),
            calls = ConvoyCall.add(s.calls, ConvoyCall(car.id, name, "Need fuel", now())),
        )
    }

    /** What the drill car (and the cars behind it, if set) drive at this tick. */
    private class DrillMoment(val carKmh: Double, val behindKmh: Double?, val stoppedSuddenly: Boolean = false)

    /**
     * The road-warning drill, once per drive, so a practice drive shows the warnings a real one
     * can give: when the first car that isn't yours is [DRILL_AT_METERS] in, it brakes hard to a stop
     * and the cars behind it stop too (the red "stopped suddenly" note), then drives on. A little
     * later it pushes on ahead and slows right down while the rest follow at 35 km/h, so the
     * slowdown note shows while you close in. Null when the drill isn't running this tick.
     */
    private fun drillStep(s: ConvoyState): DrillMoment? {
        var t = drillTick.value
        if (t < 0) {
            val car = s.carsInOrder.firstOrNull { it.id != s.myCarId } ?: return null
            if (car.metersAlongRoute < DRILL_AT_METERS || car.metersAlongRoute > s.route.lengthMeters - 8000) return null
            drillCarId.value = car.id
            t = 0
        }
        drillTick.value = t + 1
        return when (t) {
            in 0 until 15 -> DrillMoment(0.0, 0.0, stoppedSuddenly = t == 0) // stopped, everyone behind waits
            in 35 until 45 -> DrillMoment(95.0, null) // pushes on ahead
            in 45 until 70 -> DrillMoment(15.0, 35.0) // slows right down; the rest close in carefully
            else -> null
        }
    }

    /** The drill car's sudden stop, as its phone would send it (see [SuddenStops]). */
    private fun withDemoStop(s: ConvoyState): ConvoyState {
        val car = s.cars.firstOrNull { it.id == drillCarId.value } ?: return s
        val note = SuddenStops.note(SuddenStops.encode(car.metersAlongRoute))
        return s.copy(
            suddenStops = SuddenStops.add(s.suddenStops, SuddenStop(car.id, car.driver, car.metersAlongRoute, now())),
            messages = (listOf("${car.driver.removeSuffix(" (leader)")}: $note") + s.messages).take(5),
        )
    }

    private fun now(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()

    private fun stateFor(meet: Meet, phase: ConvoyPhase): ConvoyState {
        // The organiser leads; everyone else follows in the order they said yes.
        val going = meet.going.sortedBy { if (it.driver == meet.organiser) 0 else 1 }
        val cars = going.map { rsvp ->
            Car(
                id = if (rsvp.driver == MeetStore.myName()) MY_CAR_ID else "car-${rsvp.driver.lowercase()}",
                driver = if (rsvp.driver == meet.organiser) "${rsvp.driver} (leader)" else rsvp.driver,
                metersAlongRoute = 0.0,
                speedKmh = 0.0,
            )
        }
        // Practice cars get the shape their car name suggests and a colour each, so the map shows what a real convoy looks like.
        val looks = going.mapIndexed { i, rsvp ->
            val id = cars[i].id
            id to if (id == MY_CAR_ID) MyCarLook.current() else CarLook.guess(rsvp.car).let { it.copy(paint = it.paint ?: DEMO_PAINTS[i % DEMO_PAINTS.size]) }
        }.toMap()
        return ConvoyState(
            route = meet.route,
            cars = cars,
            looks = looks,
            maxGapMeters = MAX_GAP_METERS,
            maxGapSeconds = MAX_GAP_SECONDS,
            title = meet.title,
            destinationName = meet.destination.name,
            myCarId = cars.firstOrNull { it.id == MY_CAR_ID }?.id,
            phase = phase,
            meetingPointName = meet.meetingPoint.name,
            leaderCarId = cars.firstOrNull()?.id,
            stops = meet.stops,
            via = meet.via,
        )
    }

    /** On the road: cars leave in order, leader first, a short way apart. */
    private fun departed(s: ConvoyState): ConvoyState {
        val n = s.cars.size
        return s.copy(
            phase = ConvoyPhase.DRIVING,
            cars = s.cars.mapIndexed { i, car -> car.copy(metersAlongRoute = (n - 1 - i) * CAR_SPACING_METERS) },
        )
    }

    private fun step(s: ConvoyState, tick: Int): ConvoyState = when (s.phase) {
        ConvoyPhase.ENDED -> s
        ConvoyPhase.GATHERING -> gather(s, tick)
        ConvoyPhase.DRIVING -> drive(s, tick)
    }

    /**
     * Simulated drivers turn up one at a time, yours last (unless the phone's GPS is placing you).
     * When everyone is counted the convoy sets off.
     */
    private fun gather(s: ConvoyState, tick: Int): ConvoyState {
        if (tick % SECONDS_BETWEEN_ARRIVALS != 0) return s
        val waiting = s.cars.filter { it.id !in s.checkedInIds }
        if (waiting.isEmpty()) {
            return departed(s).copy(messages = (listOf("Everyone's here, setting off") + s.messages).take(5))
        }
        val arriving = waiting.firstOrNull { it.id != MY_CAR_ID }
            ?: waiting.first().takeUnless { s.myPositionFromGps }
            ?: return s
        return s.copy(checkedInIds = s.checkedInIds + arriving.id)
    }

    private fun drive(s: ConvoyState, tick: Int): ConvoyState {
        val end = s.route.lengthMeters
        val wasAllArrived = s.allArrived
        val drill = drillStep(s)
        val drillCar = s.cars.firstOrNull { it.id == drillCarId.value }

        val cars = s.cars.mapIndexed { i, car ->
            val gpsControlled = car.id == MY_CAR_ID && s.myPositionFromGps
            val arrived = car.metersAlongRoute >= end
            val behindDrillCar = drillCar != null && car.metersAlongRoute < drillCar.metersAlongRoute
            val speed = when {
                gpsControlled || arrived -> 0.0
                drill != null && car.id == drillCar?.id -> drill.carKmh
                drill?.behindKmh != null && behindDrillCar -> drill.behindKmh
                i == 3 && tick % 120 in 20..45 -> 0.0 // the 4th car gets stuck at a red light
                else -> 70.0 + (i % 3 - 1)
            }
            if (gpsControlled) car else car.copy(
                metersAlongRoute = (car.metersAlongRoute + speed / 3.6 * SPEED_UP).coerceAtMost(end),
                speedKmh = speed,
            )
        }
        // Simulated time runs SPEED_UP times faster, so the car stuck at the lights counts as slow traffic.
        val simNow = (tick * 1000 * SPEED_UP).toLong()
        slowWatch.update { w -> cars.fold(w) { m, car -> SlowTraffic.track(m, car.id, car.speedKmh, simNow) } }
        var next = s.copy(cars = cars, slowCarIds = SlowTraffic.slowIds(slowWatch.value, simNow))
        next = withDemoReport(next)
        next = withDemoCall(next)
        if (drill?.stoppedSuddenly == true) next = withDemoStop(next)
        next = next.copy(
            reports = RoadReports.prune(next.reports, now(), next.carsInOrder.lastOrNull()?.metersAlongRoute),
            suddenStops = SuddenStops.prune(next.suddenStops, now(), next.cars),
            calls = ConvoyCall.prune(next.calls, now()),
        )
        return if (!wasAllArrived && next.allArrived) {
            next.copy(messages = (listOf("Everyone has arrived at ${s.destinationName}") + s.messages).take(5))
        } else {
            next
        }
    }
}
