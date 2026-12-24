import CarPlay
import Combine
import CoreLocation
import Shared
import UIKit

/// The CarPlay screen, laid out as in Waze (and as on Android Auto): the road ahead of you on Karte's own
/// map (CarPlayMapView.swift), CarPlay's turn card and arrival bar while directions are on
/// (CarPlayDirections.swift), one Report button, and how the convoy is doing always in view.
/// Nothing here needs reading or typing while driving.
final class CarPlaySceneDelegate: UIResponder, CPTemplateApplicationSceneDelegate, CPMapTemplateDelegate {
    private var scene: CPTemplateApplicationScene?
    private var interfaceController: CPInterfaceController?
    private var carWindow: CPWindow?
    private var mapTemplate: CPMapTemplate?
    private var map: CarPlayMapViewController?
    private var watcher: Watcher?
    private var shownButtons = ""
    /// Picks which warning pops up, and when: shared with Android Auto.
    private var alerts = CarAlerts()
    /// What's on the car screen: the convoy, or your next meet while none has been started.
    private var shown: ConvoyState?
    /// CarPlay may drop an alert that comes before its template is up.
    private var templateUp = false
    /// Whether "No convoy running" was said yet, and if it named your next meet.
    private var toldNextMeet: Bool?
    /// That message, while it may still be showing: a convoy that starts takes it down.
    private var idleAlert: CPNavigationAlert?
    private var directions: CarPlayDirections?
    private var guidance = TurnByTurn.Guidance()
    private var guidanceWatcher: AnyCancellable?
    /// The map follows your own car (Waze's way), or shows the whole convoy.
    private var followMe = true
    private var report: CPGridTemplate?
    /// The convoy when the report grid was opened.
    private var reportOpened: ConvoyState?
    /// Why Start convoy didn't work, once said.
    private var toldProblem: String?
    private var reportTimer: Task<Void, Never>?
    /// Start convoy was tapped here: sharing your location starts once the convoy has your car.
    private var startedHere = false

    func templateApplicationScene(
        _ templateApplicationScene: CPTemplateApplicationScene,
        didConnect interfaceController: CPInterfaceController,
        to window: CPWindow
    ) {
        scene = templateApplicationScene
        self.interfaceController = interfaceController
        carWindow = window
        let map = CarPlayMapViewController()
        self.map = map
        window.rootViewController = map

        let template = CPMapTemplate()
        template.mapDelegate = self
        // The convoy's status is in the bar and Report on the map: both stay in view.
        template.automaticallyHidesNavigationBar = false
        template.hidesButtonsWithNavigationBar = false
        mapTemplate = template
        directions = CarPlayDirections(template: template)
        interfaceController.setRootTemplate(template, animated: false) { [weak self] _, _ in
            guard let self else { return }
            self.templateUp = true
            if let shown = self.shown { self.apply(shown) }
        }

        apply(CarIdle.shared.current())
        watcher = CarIdle.shared.watch { [weak self] state in
            DispatchQueue.main.async { self?.apply(state) }
        }
        TurnByTurn.shared.shown(on: .car)
        guidanceWatcher = TurnByTurn.shared.$guidance.receive(on: DispatchQueue.main).sink { [weak self] guidance in
            self?.guide(guidance)
        }
    }

    func templateApplicationScene(
        _ templateApplicationScene: CPTemplateApplicationScene,
        didDisconnect interfaceController: CPInterfaceController,
        from window: CPWindow
    ) {
        watcher?.cancel()
        watcher = nil
        guidanceWatcher = nil
        directions?.cancel()
        directions = nil
        TurnByTurn.shared.gone(from: .car)
        reportTimer?.cancel()
        reportTimer = nil
        report = nil
        reportOpened = nil
        toldProblem = nil
        self.interfaceController = nil
        carWindow = nil
        map = nil
        mapTemplate = nil
        scene = nil
        shownButtons = ""
        shown = nil
        templateUp = false
        toldNextMeet = nil
        idleAlert = nil
        alerts = CarAlerts()
        guidance = TurnByTurn.Guidance()
        followMe = true
        startedHere = false
    }

    private func apply(_ state: ConvoyState) {
        shown = state
        map?.update(state)
        shareLocation()
        updateButtons(state)
        guard templateUp else { return }
        mapTemplate?.guidanceBackgroundColor = Self.color(state.tone)
        directions?.show(guidance, state: state)
        if let opened = reportOpened, CarCall.companion.inTheWay(opened: opened, now: state) { closeReport() }
        if let alert = alerts.next(state: state, now: Int64(ProcessInfo.processInfo.systemUptime * 1000)) {
            present(alert)
        } else if !state.isIdle, let old = idleAlert {
            idleAlert = nil
            if mapTemplate?.currentNavigationAlert === old { mapTemplate?.dismissNavigationAlert(animated: true) { _ in } }
        }
        if state.startProblem != toldProblem {
            toldProblem = state.startProblem
            if let problem = state.startProblem { say("Not started", problem) }
        }
        // CarPlay has no status card, so it's said when the car connects, and once your next meet has loaded.
        if state.isIdle && toldNextMeet != state.hasNextMeet {
            toldNextMeet = state.hasNextMeet
            say(state.statusTitle, state.statusDetail, key: Self.idleKey)
        }
    }

    private func guide(_ new: TurnByTurn.Guidance) {
        let old = guidance
        guidance = new
        guard let state = shown else { return }
        updateButtons(state)
        guard templateUp else { return }
        directions?.show(new, state: state)
        if let problem = new.problem, problem != old.problem { say("No directions", problem) }
        if new.arrived && !old.arrived { say(new.instruction, state.nextTargetName) }
    }

    // MARK: Messages

    private static let idleKey = "idle"

    /// [title] is cut off after two lines of about ten letters on a small screen; [text] has more room.
    private func say(_ title: String, _ text: String, key: String = "say") {
        present(CarAlert(key: key, title: title, text: text, urgent: false))
    }

    /// One warning at a time: a new one takes the place of any still showing.
    private func present(_ alert: CarAlert) {
        guard let mapTemplate else { return }
        if mapTemplate.currentNavigationAlert != nil {
            mapTemplate.dismissNavigationAlert(animated: false) { [weak self] _ in self?.show(alert) }
        } else {
            show(alert)
        }
    }

    private func show(_ alert: CarAlert) {
        guard let mapTemplate else { return }
        let ok = CPAlertAction(title: "OK", style: .cancel) { [weak self] _ in
            self?.mapTemplate?.dismissNavigationAlert(animated: true) { _ in }
        }
        let popUp = CPNavigationAlert(
            titleVariants: [alert.title],
            subtitleVariants: alert.text.isEmpty ? [] : [alert.text],
            image: nil,
            primaryAction: ok,
            secondaryAction: nil,
            duration: TimeInterval(alert.seconds)
        )
        idleAlert = alert.key == Self.idleKey ? popUp : nil
        mapTemplate.present(navigationAlert: popUp, animated: true)
    }

    // MARK: Buttons

    /// The buttons follow the convoy: none yet, waiting at the meeting point, driving, or ended.
    /// Words in the bar: how the convoy is, and what you do once. Round ones on the map: what you do on the road.
    private func updateButtons(_ state: ConvoyState) {
        guard let mapTemplate else { return }
        let practice = ConvoySession.shared.isPractice()
        let call = GatherCall.shared.shortLabel(state: state)
        let waiting = state.isGathering && !state.isIdle
        let driving = state.phase == .driving
        let navigating = guidance.navigating
        let canNavigate = !practice && (state.hasNextMeet || waiting || driving)
        let canFollow = driving && (state.myCar != nil || (navigating && guidance.me != nil))
        let key = "\(state.phase) \(state.isIdle) \(state.hasNextMeet) \(state.canStart) \(state.shortStatus) \(state.amLeader) "
            + "\(practice) \(call ?? "") \(navigating) \(guidance.muted) \(canFollow) \(followMe)"
        guard key != shownButtons else { return }
        shownButtons = key

        var leading: [CPBarButton] = []
        // How the convoy is; tapped, it says more.
        if !state.isIdle || state.hasNextMeet {
            leading.append(CPBarButton(title: Self.dot(state.tone) + state.shortStatus) { [weak self] _ in
                guard let self, let now = self.shown else { return }
                let more = now.isGathering && !now.isIdle ? now.statusTitle : now.statusDetail
                self.say(now.shortStatus, [more, now.roadStopsLine].compactMap { $0 }.joined(separator: "\n"))
            })
        }
        if state.canStart {
            leading.append(CPBarButton(title: CarIdle.shared.START) { [weak self] _ in self?.startConvoy() })
        }
        if waiting && state.amLeader {
            leading.append(CPBarButton(title: "Set off") { _ in ConvoySession.shared.setOff() })
        }

        var trailing: [CPBarButton] = []
        if waiting, let call {
            trailing.append(CPBarButton(title: call) { [weak self] _ in
                if let now = self?.shown { self?.say("Sent", GatherCall.shared.told(state: now)) }
                GatherCall.shared.send()
            })
        }
        if state.isIdle && !state.hasNextMeet {
            trailing.append(CPBarButton(title: CarIdle.shared.PRACTICE) { _ in CarIdle.shared.startPractice() })
        } else if practice {
            // A drive with real cars is ended on the phone; a practice one, which may have been started here, here too.
            trailing.append(CPBarButton(title: "End") { _ in ConvoySession.shared.endConvoy() })
        } else if !navigating {
            trailing.append(CPBarButton(title: "Maps") { [weak self] _ in self?.showDirectionsChoice() })
        }
        mapTemplate.leadingNavigationBarButtons = leading
        mapTemplate.trailingNavigationBarButtons = trailing

        var round: [CPMapButton] = []
        if driving {
            round.append(button("exclamationmark.triangle.fill", CarCall.companion.BUTTON) { [weak self] in self?.openReport() })
        }
        if navigating {
            round.append(guidance.muted
                ? button("speaker.slash.fill", "Sound on") { TurnByTurn.shared.toggleMute() }
                : button("speaker.wave.2.fill", "Mute") { TurnByTurn.shared.toggleMute() })
            round.append(button("xmark", "Exit") { TurnByTurn.shared.stop() })
        } else if canNavigate {
            round.append(button("location.north.fill", CarIdle.shared.NAVIGATE) { [weak self] in
                if let now = self?.shown { TurnByTurn.shared.start(targets: now.navigationPoints) }
            })
        }
        if canFollow {
            round.append(button(followMe ? "car.2.fill" : "location.fill", followMe ? "Whole convoy" : "My car") { [weak self] in
                guard let self else { return }
                self.followMe.toggle()
                self.map?.follow(me: self.followMe)
                if let now = self.shown { self.updateButtons(now) }
            })
        }
        mapTemplate.mapButtons = round
    }

    private func button(_ symbol: String, _ label: String, action: @escaping () -> Void) -> CPMapButton {
        let button = CPMapButton { _ in action() }
        button.image = CarPlayPictures.mapButton(symbol, label: label)
        return button
    }

    /// CarPlay picks the colour of the words in its bar, so the convoy's own colour goes before them.
    private static func dot(_ tone: ConvoyTone) -> String {
        switch tone {
        case .waiting: return "🔵 "
        case .together: return "🟢 "
        case .split: return "🔴 "
        default: return ""
        }
    }

    /// As the phone's pills and Android Auto's card. Always a strong colour, as the turn's picture is white.
    private static func color(_ tone: ConvoyTone) -> UIColor {
        switch tone {
        case .waiting: return MapInk.ui("#2F6FD6")
        case .together: return MapInk.ui("#1E7A3C")
        case .split: return MapInk.ui("#C62828")
        default: return MapInk.ui("#4A4F55")
        }
    }

    // MARK: Starting your meet

    private func startConvoy() {
        startedHere = CarIdle.shared.startNextMeet()
        shareLocation()
    }

    /// Your location goes to the convoy once it has your car, as when it's started on the phone (ConvoyView).
    private func shareLocation() {
        guard startedHere, ConvoySession.shared.wantsLocation() else { return }
        startedHere = false
        if CLLocationManager().authorizationStatus == .notDetermined { say("Allow location", "On your phone, so the convoy sees your car") }
        MyLocation.shared.start()
        if MyLocation.shared.status == .denied { say("Location is off", "Allow it for Karte on your phone, so the convoy sees you") }
    }

    // MARK: Report

    /// Big pictures, one tap, and back to the map. It closes by itself when nothing is tapped.
    private func openReport() {
        guard let interfaceController, report == nil || interfaceController.topTemplate !== report else { return }
        let grid = CPGridTemplate(title: CarCall.companion.TITLE, gridButtons: CarCall.entries.map { call in
            CPGridButton(titleVariants: [call.label], image: CarPlayPictures.call(call)) { [weak self] _ in
                call.send()
                self?.closeReport()
                self?.say("Sent", call.told)
            }
        })
        report = grid
        reportOpened = shown
        interfaceController.pushTemplate(grid, animated: true, completion: nil)
        reportTimer?.cancel()
        reportTimer = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: UInt64(CarCall.companion.CLOSE_AFTER_MS) * 1_000_000)
            if !Task.isCancelled { self?.closeReport() }
        }
    }

    private func closeReport() {
        reportTimer?.cancel()
        reportTimer = nil
        guard let grid = report else { return }
        report = nil
        reportOpened = nil
        // The driver may have gone back already.
        if interfaceController?.topTemplate === grid { interfaceController?.popTemplate(animated: true, completion: nil) }
    }

    // MARK: Other navigation apps

    /// Another app started navigating in the car: Karte's directions make way, as CarPlay asks.
    func mapTemplateDidCancelNavigation(_ mapTemplate: CPMapTemplate) {
        TurnByTurn.shared.stop()
    }

    /// With another app on the car's screen, the next turn and the convoy's warnings still show as a banner.
    func mapTemplate(_ mapTemplate: CPMapTemplate, shouldShowNotificationFor maneuver: CPManeuver) -> Bool { true }

    func mapTemplate(_ mapTemplate: CPMapTemplate, shouldShowNotificationFor navigationAlert: CPNavigationAlert) -> Bool { true }

    /// Hands directions to Waze or Google Maps. CarPlay shows one navigation app at a time,
    /// so the convoy view goes to the background until the driver switches back.
    private func showDirectionsChoice() {
        guard let interfaceController, let shown else { return }
        // Waze takes one place, so both apps go to the next stop (or the finish if none are left).
        let place = shown.nextTarget
        let close: () -> Void = { interfaceController.dismissTemplate(animated: true, completion: nil) }

        let sheet = CPActionSheetTemplate(
            title: "Directions to \(shown.nextTargetName)",
            message: nil,
            actions: [
                CPAlertAction(title: "Waze", style: .default) { [weak self] _ in
                    close()
                    self?.scene?.open(NavigationHandoff.wazeApp(to: place), options: nil, completionHandler: nil)
                },
                CPAlertAction(title: "Google Maps", style: .default) { [weak self] _ in
                    close()
                    self?.scene?.open(NavigationHandoff.googleMapsApp(to: place), options: nil, completionHandler: nil)
                },
                CPAlertAction(title: "Cancel", style: .cancel) { _ in close() },
            ]
        )
        interfaceController.presentTemplate(sheet, animated: true, completion: nil)
    }
}
