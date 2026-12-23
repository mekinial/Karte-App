import AVFoundation
import Combine
import CoreLocation
import FerrostarCore
import FerrostarCoreFFI
import Foundation
import Shared

/// In-app turn-by-turn directions with spoken instructions, using Ferrostar (open source, BSD).
/// Routes come from Valhalla. The Waze and Google Maps buttons stay as the other way to navigate.
///
/// Only the places to drive to and your own position are sent to the routing server, and only
/// while you are navigating.
///
/// Directions keep going with the screen locked or another app in front, for drivers and for
/// someone only watching: this has its own GPS (separate from MyLocation, which alone sends your
/// position to the convoy), allowed to run in the background while directions are on. iOS shows
/// the blue location pill meanwhile. The GPS stops when directions stop: Cancel/End, leaving the
/// convoy screen (unless the car shows them too), the convoy ending, or a couple of minutes after arriving.
@MainActor
final class TurnByTurn: ObservableObject {
    static let shared = TurnByTurn()

    /// FOSSGIS's public Valhalla server: free and needs no account, but it is a shared community
    /// service meant for light use. Before release, switch to your own Valhalla or a hosted one.
    private static let valhallaURL = "https://valhalla1.openstreetmap.de/route"

    /// What the screen shows while navigating.
    struct Guidance {
        var active = false
        var loading = false
        /// "Turn right onto Raffles Avenue".
        var instruction = ""
        /// The road after, when the next turn comes quickly.
        var then: String?
        /// The next turn: its picture on the phone, the car screen and the lock screen.
        var turn = Turn.straight
        /// "350 m" to the next turn.
        var distanceToTurn = ""
        var metersToTurn = 0.0
        /// "12.4 km · 18 min" to go.
        var remaining = ""
        var metersLeft = 0.0
        var secondsLeft = 0.0
        /// Where the directions lead, for the map.
        var line: [CLLocationCoordinate2D] = []
        /// Your position on the road, and the way you're heading.
        var me: CLLocationCoordinate2D?
        var heading: Double?
        var rerouting = false
        var arrived = false
        var problem: String?
        var muted = false

        /// SF Symbol for the next turn.
        var symbol: String { turn.symbol }
        /// Directions are on and haven't failed: also while the way is being worked out.
        var navigating: Bool { active && problem == nil }
        /// There's a turn to show, or that you've arrived.
        var hasTurn: Bool { navigating && !loading && !instruction.isEmpty }
    }

    /// The screens showing the directions: the phone's convoy screen, and the car's.
    enum Viewer { case phone, car }
    private var viewers = Set<Viewer>()

    func shown(on viewer: Viewer) { viewers.insert(viewer) }

    /// Directions end when the last screen showing them is gone, so leaving the phone's doesn't stop the car's.
    func gone(from viewer: Viewer) {
        viewers.remove(viewer)
        if viewers.isEmpty { stop() }
    }

    @Published private(set) var guidance = Guidance()

    /// Runs only between start and stop (or a failure), so background updates are only ever on while
    /// directions are. Needs the "location" background mode (project.yml).
    private let location = CoreLocationProvider(activityType: .automotiveNavigation, allowBackgroundLocationUpdates: true)
    private let voice = CleanSpeech()
    private lazy var speech = SpokenInstructionObserver(synthesizer: voice, isMuted: false)
    private var core: FerrostarCore?
    /// Decides when to ask for a new route (FerrostarCore only keeps a weak reference to it).
    private let reroute = RerouteWhenLost()
    private var updates: AnyCancellable?
    private var task: Task<Void, Never>?
    /// Goes up with each start and stop, so a late callback from directions already stopped is ignored.
    private var session = 0
    /// Stops directions when the convoy ends, also with the screen off (the convoy screen isn't watching then).
    private var convoyWatcher: Watcher?
    private var convoyRan = false
    /// Stops directions (and their GPS) a little while after arriving.
    private var arrivedTask: Task<Void, Never>?

    private init() {}

    private func makeCore() throws -> FerrostarCore {
        if let core { return core }
        let config = SwiftNavigationControllerConfig(
            waypointAdvance: .waypointWithinRange(100.0),
            stepAdvanceCondition: stepAdvanceDistanceEntryAndExit(
                distanceToEndOfStep: 30,
                distanceAfterEndOfStep: 5,
                minimumHorizontalAccuracy: 32
            ),
            arrivalStepAdvanceCondition: stepAdvanceDistanceToEndOfStep(distance: 10, minimumHorizontalAccuracy: 32),
            routeDeviationTracking: .staticThreshold(minimumHorizontalAccuracy: 15, maxAcceptableDeviation: 50),
            snappedLocationCourseFiltering: .snapToRoute
        )
        let routes = try WellKnownRouteProvider.valhalla(endpointUrl: Self.valhallaURL, profile: "auto")
            .withJsonOptions(options: ["units": "kilometers", "language": "en-GB"])
        // The public server asks apps to say who they are.
        let settings = URLSessionConfiguration.default
        settings.httpAdditionalHeaders = ["User-Agent": "Karte/0.1 (convoy app, development)"]
        settings.timeoutIntervalForRequest = 20
        let made = try FerrostarCore(
            wellKnownRouteProvider: routes,
            locationProvider: location,
            navigationControllerConfig: config,
            networkSession: URLSession(configuration: settings),
            spokenInstructionObserver: speech
        )
        made.delegate = reroute
        updates = made.$state.receive(on: DispatchQueue.main).sink { [weak self] state in
            self?.show(state)
        }
        core = made
        return made
    }

    /// Directions through `targets` in order (the next stop, the ones after, then the finish).
    func start(targets: [NavPoint]) {
        guard !targets.isEmpty else { return }
        task?.cancel()
        arrivedTask?.cancel()
        arrivedTask = nil
        session += 1
        let mine = session
        reroute.start.begin()
        guidance = Guidance(active: true, loading: true, muted: guidance.muted)
        convoyWatcher?.cancel()
        // The shared code reports from a background thread; stopping happens on the main one.
        convoyRan = false
        convoyWatcher = ConvoySession.shared.watch { @Sendable state in
            let ended = state.isEnded
            let failed = state.startProblem != nil
            Task { @MainActor in
                let directions = TurnByTurn.shared
                guard directions.session == mine else { return }
                // One that was already over (directions to your next meet, from the car) doesn't count.
                if !ended { directions.convoyRan = true } else if directions.convoyRan && !failed { directions.stop() }
            }
        }
        // Spoken over music or a podcast, which dips meanwhile, instead of stopping it.
        PhoneVoice.shared.prepare()
        // Someone only watching a convoy may never have been asked for location.
        if CLLocationManager().authorizationStatus == .notDetermined { MyLocation.shared.askPermission() }
        task = Task { @MainActor in
            do {
                let core = try makeCore()
                location.startUpdating()
                guard let here = await firstFix() else {
                    fail("Waiting for your location. Check Location is on for Karte, then try again.")
                    return
                }
                // Pass-through points shape a scenic route: driven through, never announced as an arrival.
                let waypoints = targets.map {
                    Waypoint(
                        coordinate: GeographicCoordinate(lat: $0.location.lat, lng: $0.location.lng),
                        kind: $0.passThrough ? .via : .break,
                        properties: nil
                    )
                }
                guard let route = try await core.getRoutes(initialLocation: here, waypoints: waypoints).first else {
                    fail("No road route found. Try Waze or Google Maps.")
                    return
                }
                // Stopped while the route was loading: start nothing (no voice, no GPS with no card on screen).
                try Task.checkCancellation()
                guard guidance.active else { return }
                try core.startNavigation(route: route)
            } catch is CancellationError {
                return
            } catch {
                fail("Couldn't get directions (no internet?). Try Waze or Google Maps.")
            }
        }
    }

    func stop() {
        session += 1
        task?.cancel()
        arrivedTask?.cancel()
        arrivedTask = nil
        convoyWatcher?.cancel()
        convoyWatcher = nil
        core?.stopNavigation()
        // Also when stopped while the route was still loading (navigation not started yet).
        location.stopUpdating()
        speech.stopAndClearQueue()
        guidance = Guidance(muted: guidance.muted)
    }

    func toggleMute() {
        speech.toggleMute()
        guidance.muted.toggle()
    }

    private func fail(_ problem: String) {
        location.stopUpdating()
        guidance.loading = false
        guidance.problem = problem
    }

    /// Your current position, waiting up to 20 seconds for the first fix.
    private func firstFix() async -> UserLocation? {
        for _ in 0 ..< 40 {
            if let fix = location.lastLocation { return fix }
            try? await Task.sleep(nanoseconds: 500_000_000)
            if Task.isCancelled { return nil }
        }
        return nil
    }

    private func show(_ state: NavigationState?) {
        guard let state, guidance.active else { return }
        let line = state.routeGeometry.map { CLLocationCoordinate2D(latitude: $0.lat, longitude: $0.lng) }
        switch state.tripState {
        case .navigating:
            let primary = state.currentVisualInstruction?.primaryContent
            let text = primary?.text ?? state.currentStep?.instruction ?? "Follow the route"
            let progress = state.currentProgress
            let me = state.preferredUserLocation
            var next = Guidance(active: true, muted: guidance.muted)
            next.instruction = primary == nil && state.currentStep == nil ? text : TurnByTurnText.shared.instruction(
                type: primary.flatMap { $0.maneuverType }.map { String(describing: $0) },
                modifier: primary.flatMap { $0.maneuverModifier }.map { String(describing: $0) },
                road: text
            )
            next.then = state.currentVisualInstruction?.secondaryContent.map { TurnByTurnText.shared.clean(text: $0.text) }
            next.turn = Turn.companion.of(
                type: primary.flatMap { $0.maneuverType }.map { String(describing: $0) },
                modifier: primary.flatMap { $0.maneuverModifier }.map { String(describing: $0) }
            )
            if let progress {
                next.metersToTurn = progress.distanceToNextManeuver
                next.metersLeft = progress.distanceRemaining
                next.secondsLeft = progress.durationRemaining
                next.distanceToTurn = TurnByTurnText.shared.distance(meters: progress.distanceToNextManeuver)
                next.remaining = "\(TurnByTurnText.shared.distance(meters: progress.distanceRemaining)) · \(TurnByTurnText.shared.duration(seconds: progress.durationRemaining))"
            }
            next.line = line
            if let me {
                next.me = CLLocationCoordinate2D(latitude: me.coordinates.lat, longitude: me.coordinates.lng)
                next.heading = me.courseOverGround.map { Double($0.degrees) }
            }
            next.rerouting = state.isCalculatingNewRoute
            // Off the route altogether: the old step's turn no longer applies (Ferrostar stops giving one),
            // so say so until the new route comes (as on Android).
            var offRoute = false
            if case let .deviation(kind: kind)? = state.currentDeviation, case .completelyOffRoute = kind { offRoute = true }
            let start = reroute.start
            let fix = location.lastLocation.map { LatLng(lat: $0.coordinates.lat, lng: $0.coordinates.lng) }
            var toStart: Double?
            if let fix, start.needsRoute {
                let route = state.routeGeometry.map { LatLng(lat: $0.lat, lng: $0.lng) }
                if offRoute {
                    toStart = start.metersToStart(line: route, me: fix)?.doubleValue
                } else {
                    start.onRoute(line: route, me: fix)
                }
            }
            if offRoute, let toStart {
                next.instruction = TurnByTurnText.shared.TO_START
                next.then = nil
                next.turn = .toStart
                next.metersToTurn = toStart
                next.distanceToTurn = TurnByTurnText.shared.distance(meters: toStart)
                next.rerouting = false
            } else if offRoute {
                next.instruction = TurnByTurnText.shared.OFF_ROUTE
                next.then = nil
                next.turn = .offRoute
                next.metersToTurn = 0
                next.distanceToTurn = ""
                next.rerouting = true
            }
            guidance = next
        case .complete:
            // Arrived: directions and their GPS stop a little later by themselves, so a phone in a
            // pocket isn't kept awake for hours (as on Android). The card stays until then.
            if arrivedTask == nil {
                let mine = session
                arrivedTask = Task { @MainActor [weak self] in
                    try? await Task.sleep(nanoseconds: UInt64(LocationNotice.shared.ARRIVED_STOP_MS) * 1_000_000)
                    guard let self, !Task.isCancelled, self.session == mine else { return }
                    self.stop()
                }
            }
            guidance = Guidance(active: true, instruction: "You've arrived", turn: .arrive, line: line, arrived: true, muted: guidance.muted)
        case .idle:
            break
        }
    }
}

/// A new route only when you've left the route altogether, as before Ferrostar 0.61 (and as on Android).
/// Being on a later part of the same route (a shortcut, or GPS jumping ahead) keeps it: the shared
/// public routing server is meant for light use. Setting a delegate replaces Ferrostar's default
/// handling, so the new route is also taken here, as the default did.
private final class RerouteWhenLost: FerrostarCoreDelegate {
    /// Whether the route has been reached yet (as on Android).
    let start = RouteStart()

    func core(_: FerrostarCore, didStartWith _: FerrostarCoreFFI.Route) {}

    func core(
        _: FerrostarCore,
        correctiveActionForDeviation deviation: DeviationKind,
        remainingWaypoints waypoints: [Waypoint]
    ) -> CorrectiveAction {
        if case .completelyOffRoute = deviation, start.wantsNewRoute() { return .getNewRoutes(waypoints: waypoints) }
        return .doNothing
    }

    func core(_ core: FerrostarCore, loadedAlternateRoutes routes: [FerrostarCoreFFI.Route]) {
        if let route = routes.first { try? core.startNavigation(route: route) }
    }
}

/// Speaks each instruction with one name per road (see TurnByTurnText.clean in the shared code).
private final class CleanSpeech: SpeechSynthesizer {
    // The same voice as the driving warnings, so the two take turns instead of talking over each other.
    private var synth: AVSpeechSynthesizer { PhoneVoice.shared.synth }

    var isSpeaking: Bool { synth.isSpeaking }

    func speak(_ utterance: AVSpeechUtterance) {
        let clean = AVSpeechUtterance(string: TurnByTurnText.shared.clean(text: utterance.speechString))
        clean.voice = AVSpeechSynthesisVoice(language: "en-GB")
        synth.speak(clean)
    }

    @discardableResult
    func stopSpeaking(at boundary: AVSpeechBoundary) -> Bool {
        synth.stopSpeaking(at: boundary)
    }
}
