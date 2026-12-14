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
    private var wasTogether = true
    private var shownButtons = ""
    // The slow car last told about, so each one pops up once.
    private var toldSlowCar: String?
    // The sudden stop last told about.
    private var toldStop: SuddenStop?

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
    }

    private func apply(_ state: ConvoyState) {
        map?.update(state)
        updateButtons(state)
        // Alert once when the convoy splits, not on every update.
        if wasTogether && !state.isTogether {
            presentSplitAlert(state)
        }
        wasTogether = state.isTogether
        let stop = state.suddenStopAhead
        if let stop, stop.stop != toldStop {
            presentStopAlert(stop)
        }
        toldStop = stop?.stop
        let slow = state.slowAhead
        if let slow, slow.car.id != toldSlowCar, stop == nil {
            presentSlowAlert(slow)
        }
        toldSlowCar = slow?.car.id
    }

    /// A car that stopped suddenly ahead: the most urgent thing on the road, so it replaces any alert showing.
    private func presentStopAlert(_ stop: SuddenStopAhead) {
        guard let mapTemplate else { return }
        if mapTemplate.currentNavigationAlert != nil {
            mapTemplate.dismissNavigationAlert(animated: false) { [weak self] _ in self?.showStopAlert(stop) }
        } else {
            showStopAlert(stop)
        }
    }

    private func showStopAlert(_ stop: SuddenStopAhead) {
        guard let mapTemplate else { return }
        let ok = CPAlertAction(title: "OK", style: .cancel) { [weak self] _ in
            self?.mapTemplate?.dismissNavigationAlert(animated: true) { _ in }
        }
        let alert = CPNavigationAlert(
            titleVariants: ["Car stopped suddenly"],
            subtitleVariants: [stop.text],
            image: nil,
            primaryAction: ok,
            secondaryAction: nil,
            duration: 12
        )
        mapTemplate.present(navigationAlert: alert, animated: true)
    }

    /// A convoy car stopped or crawling ahead, for a few seconds. Not over the split alert, which asks for an answer.
    private func presentSlowAlert(_ slow: SlowAhead) {
        guard let mapTemplate, mapTemplate.currentNavigationAlert == nil else { return }
        let ok = CPAlertAction(title: "OK", style: .cancel) { [weak self] _ in
            self?.mapTemplate?.dismissNavigationAlert(animated: true) { _ in }
        }
        let alert = CPNavigationAlert(
            titleVariants: ["Slow car ahead"],
            subtitleVariants: [slow.text],
            image: nil,
            primaryAction: ok,
            secondaryAction: nil,
            duration: 8
        )
        mapTemplate.present(navigationAlert: alert, animated: true)
    }

    /// The buttons follow the convoy: waiting at the meeting point, driving, or ended.
    private func updateButtons(_ state: ConvoyState) {
        guard let mapTemplate else { return }
        let key = state.isEnded ? "ended" : state.isGathering ? (state.amLeader ? "gather-lead" : "gather") : "drive"
        guard key != shownButtons else { return }
        shownButtons = key
        let maps = CPBarButton(title: "Maps") { [weak self] _ in self?.showDirectionsChoice() }
        switch key {
        case "ended":
            mapTemplate.leadingNavigationBarButtons = []
            mapTemplate.trailingNavigationBarButtons = [maps]
        case "gather-lead":
            mapTemplate.leadingNavigationBarButtons = [CPBarButton(title: "Set off") { _ in ConvoySession.shared.setOff() }]
            mapTemplate.trailingNavigationBarButtons = [maps]
        case "gather":
            mapTemplate.leadingNavigationBarButtons = [CPBarButton(title: "Running late") { _ in
                ConvoySession.shared.sendQuickCall(text: "Running late, go without me if you need to")
            }]
            mapTemplate.trailingNavigationBarButtons = [maps]
        default:
            mapTemplate.leadingNavigationBarButtons = [
                CPBarButton(title: "Regroup") { _ in ConvoySession.shared.requestRegroup() },
                CPBarButton(title: "Pulled over") { _ in ConvoySession.shared.sendQuickCall(text: "Pulled over") },
            ]
            mapTemplate.trailingNavigationBarButtons = [
                CPBarButton(title: "Fuel") { _ in ConvoySession.shared.sendQuickCall(text: "Need fuel at the next stop") },
                maps,
            ]
        }
    }

    private func presentSplitAlert(_ state: ConvoyState) {
        guard let mapTemplate else { return }
        let regroup = CPAlertAction(title: "Regroup", style: .default) { [weak self] _ in
            ConvoySession.shared.requestRegroup()
            self?.mapTemplate?.dismissNavigationAlert(animated: true) { _ in }
        }
        let dismiss = CPAlertAction(title: "OK", style: .cancel) { [weak self] _ in
            self?.mapTemplate?.dismissNavigationAlert(animated: true) { _ in }
        }
        let alert = CPNavigationAlert(
            titleVariants: [state.statusTitle],
            // You are told what to do (wait, or catch up); otherwise who fell behind.
            subtitleVariants: [state.myPrompt ?? state.statusDetail],
            image: nil,
            primaryAction: regroup,
            secondaryAction: dismiss,
            duration: 10
        )
        mapTemplate.present(navigationAlert: alert, animated: true)
    }

    /// Hands directions to Waze or Google Maps. CarPlay shows one navigation app at a time,
    /// so the convoy view goes to the background until the driver switches back.
    private func showDirectionsChoice() {
        guard let interfaceController else { return }
        // Waze takes one place, so both apps go to the next stop (or the finish if none are left).
        let place = ConvoySession.shared.current().nextTarget
        let close: () -> Void = { interfaceController.dismissTemplate(animated: true, completion: nil) }

        let sheet = CPActionSheetTemplate(
            title: "Directions to \(ConvoySession.shared.current().nextTargetName)",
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
