import CarPlay
import Shared
import UIKit

/// The CarPlay screen. As a navigation app it draws its own view (the convoy radar)
/// under a map template that holds the buttons. Nothing here needs reading or typing while driving.
final class CarPlaySceneDelegate: UIResponder, CPTemplateApplicationSceneDelegate {
    private var scene: CPTemplateApplicationScene?
    private var interfaceController: CPInterfaceController?
    private var carWindow: CPWindow?
    private var mapTemplate: CPMapTemplate?
    private let radar = ConvoyRadarViewController()
    private var watcher: Watcher?
    private var wasTogether = true

    func templateApplicationScene(
        _ templateApplicationScene: CPTemplateApplicationScene,
        didConnect interfaceController: CPInterfaceController,
        to window: CPWindow
    ) {
        scene = templateApplicationScene
        self.interfaceController = interfaceController
        carWindow = window
        window.rootViewController = radar

        let template = CPMapTemplate()
        template.leadingNavigationBarButtons = [
            CPBarButton(title: "Regroup") { _ in ConvoySimulator.shared.requestRegroup() },
            CPBarButton(title: "Pulled over") { _ in
                ConvoySimulator.shared.sendQuickCall(from: ConvoySimulator.shared.ME, text: "Pulled over")
            },
        ]
        template.trailingNavigationBarButtons = [
            CPBarButton(title: "Fuel") { _ in
                ConvoySimulator.shared.sendQuickCall(from: ConvoySimulator.shared.ME, text: "Need fuel at the next stop")
            },
            CPBarButton(title: "Maps") { [weak self] _ in self?.showDirectionsChoice() },
        ]
        mapTemplate = template
        interfaceController.setRootTemplate(template, animated: false, completion: nil)

        let convoy = ConvoySimulator.shared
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
        mapTemplate = nil
        scene = nil
    }

    private func apply(_ state: ConvoyState) {
        radar.update(state)
        // Alert once when the convoy splits, not on every update.
        if wasTogether && !state.isTogether {
            presentSplitAlert(state)
        }
        wasTogether = state.isTogether
    }

    private func presentSplitAlert(_ state: ConvoyState) {
        guard let mapTemplate else { return }
        let regroup = CPAlertAction(title: "Regroup", style: .default) { [weak self] _ in
            ConvoySimulator.shared.requestRegroup()
            self?.mapTemplate?.dismissNavigationAlert(animated: true) { _ in }
        }
        let dismiss = CPAlertAction(title: "OK", style: .cancel) { [weak self] _ in
            self?.mapTemplate?.dismissNavigationAlert(animated: true) { _ in }
        }
        let alert = CPNavigationAlert(
            titleVariants: [state.statusTitle],
            // The leader is told what to do; everyone else sees who fell behind.
            subtitleVariants: [state.amLeader ? (state.leaderPrompt ?? state.statusDetail) : state.statusDetail],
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
        let place = ConvoySimulator.shared.current().nextTarget
        let close: () -> Void = { interfaceController.dismissTemplate(animated: true, completion: nil) }

        let sheet = CPActionSheetTemplate(
            title: "Directions to \(ConvoySimulator.shared.current().nextTargetName)",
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
