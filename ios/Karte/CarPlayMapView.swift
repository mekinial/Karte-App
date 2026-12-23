import Combine
import MapLibre
import Shared
import UIKit

/// The CarPlay screen behind the buttons: the same convoy map as the phone (ConvoyMap.swift), in
/// Karte's own style, with each car in its own shape and colour. On the road it follows your own car
/// with the road ahead, as Waze does, or the whole convoy ([follow]); CarPlay's bars and buttons sit
/// over its edges, so what matters is kept in the part left uncovered (the screen's safe area).
final class CarPlayMapViewController: UIViewController {
    private let coordinator = ConvoyMapCoordinator()
    private var state: ConvoyState?
    private var guidance = TurnByTurn.Guidance()
    private var directions: AnyCancellable?

    override func loadView() {
        let dark = traitCollection.userInterfaceStyle != .light // CarPlay is mostly dark; light only when the car asks
        let map = MLNMapView(frame: .zero, styleURL: MapInk.styleURL(dark: dark))
        coordinator.followMe = true
        coordinator.attach(map, dark: dark)
        map.logoView.isHidden = true // it slid under the round buttons; the map credit (i) stays
        view = map
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        // Day and night follow the car's own setting (many cars switch with their headlights).
        registerForTraitChanges([UITraitUserInterfaceStyle.self]) { (controller: CarPlayMapViewController, _) in
            controller.coordinator.setDark(controller.traitCollection.userInterfaceStyle != .light)
        }
        // With directions on in the app, the map follows your own car, as on the phone.
        directions = TurnByTurn.shared.$guidance.receive(on: DispatchQueue.main).sink { [weak self] guidance in
            guard let self else { return }
            self.guidance = guidance
            if let state = self.state { self.coordinator.show(state, guidance: guidance) }
        }
    }

    override func viewSafeAreaInsetsDidChange() {
        super.viewSafeAreaInsetsDidChange()
        coordinator.setPadding(view.safeAreaInsets)
    }

    /// Your own car with the road ahead, or the whole convoy.
    func follow(me: Bool) {
        loadViewIfNeeded()
        coordinator.followMe = me
    }

    func update(_ state: ConvoyState) {
        self.state = state
        loadViewIfNeeded()
        coordinator.show(state, guidance: guidance)
    }

    deinit {
        coordinator.stop()
    }
}
