import CarPlay
import Shared
import UIKit

/// The CarPlay screen. As a navigation app it draws its own view (the convoy map, CarPlayMapView.swift)
/// under a map template that holds the buttons. Nothing here needs reading or typing while driving.
final class CarPlaySceneDelegate: UIResponder, CPTemplateApplicationSceneDelegate {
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
    /// Whether "No convoy running" was said yet, and if it named your next meet.
    private var toldNextMeet: Bool?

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
        mapTemplate = template
        interfaceController.setRootTemplate(template, animated: false, completion: nil)

        let convoy = ConvoySession.shared
        convoy.start()
        apply(convoy.current())
        watcher = convoy.watch { [weak self] state in
            DispatchQueue.main.async { self?.apply(state) }
        }
    }

    func templateApplicationScene(
        _ templateApplicationScene: CPTemplateApplicationScene,
        didDisconnect interfaceController: CPInterfaceController,
        from window: CPWindow
    ) {
        watcher?.cancel()
        watcher = nil
        self.interfaceController = nil
        carWindow = nil
        map = nil
        mapTemplate = nil
        scene = nil
        shownButtons = ""
        shown = nil
        toldNextMeet = nil
        alerts = CarAlerts()
    }

    private func apply(_ convoy: ConvoyState) {
        let state = CarIdle.shared.onCar(convoy: convoy)
        shown = state
        map?.update(state)
        updateButtons(state)
        if let alert = alerts.next(state: state, now: Int64(ProcessInfo.processInfo.systemUptime * 1000)) {
            present(alert)
        }
        // CarPlay has no status card, so it's said when the car connects, and once your next meet has loaded.
        if state.isIdle && toldNextMeet != state.hasNextMeet {
            toldNextMeet = state.hasNextMeet
            present(CarAlert(key: "idle", title: state.statusTitle, text: state.statusDetail, urgent: false))
        }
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
        mapTemplate.present(navigationAlert: CPNavigationAlert(
            titleVariants: [alert.title],
            subtitleVariants: [alert.text],
            image: nil,
            primaryAction: ok,
            secondaryAction: nil,
            duration: TimeInterval(alert.seconds)
        ), animated: true)
    }

    /// The buttons follow the convoy: waiting at the meeting point, driving, or ended.
    private func updateButtons(_ state: ConvoyState) {
        guard let mapTemplate else { return }
        let key = state.isIdle ? (state.hasNextMeet ? "next-meet" : "idle") : state.isEnded ? "ended" : state.isGathering ? (state.amLeader ? "gather-lead" : GatherCall.shared.label(state: state) == nil ? "gather-here" : "gather") : "drive"
        guard key != shownButtons else { return }
        shownButtons = key
        let maps = CPBarButton(title: "Maps") { [weak self] _ in self?.showDirectionsChoice() }
        switch key {
        case "idle":
            mapTemplate.leadingNavigationBarButtons = []
            mapTemplate.trailingNavigationBarButtons = [CPBarButton(title: CarIdle.shared.PRACTICE) { _ in CarIdle.shared.startPractice() }]
        case "ended", "next-meet":
            mapTemplate.leadingNavigationBarButtons = []
            mapTemplate.trailingNavigationBarButtons = [maps]
        case "gather-lead", "gather", "gather-here":
            var buttons: [CPBarButton] = []
            if state.amLeader { buttons.append(CPBarButton(title: "Set off") { _ in ConvoySession.shared.setOff() }) }
            if let label = GatherCall.shared.shortLabel(state: state) {
                buttons.append(CPBarButton(title: label) { _ in GatherCall.shared.send() })
            }
            mapTemplate.leadingNavigationBarButtons = buttons
            mapTemplate.trailingNavigationBarButtons = [maps]
        default:
            mapTemplate.leadingNavigationBarButtons = [
                CPBarButton(title: "Pulled over") { _ in ConvoySession.shared.sendQuickCall(text: "Pulled over") },
            ]
            mapTemplate.trailingNavigationBarButtons = [
                CPBarButton(title: "Fuel") { _ in ConvoySession.shared.sendQuickCall(text: "Need fuel at the next stop") },
                maps,
            ]
        }
    }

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
