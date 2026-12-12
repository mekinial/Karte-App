import Foundation
import SwiftUI
import Shared

/// Keeps the phone screen in step with the shared convoy (the Kotlin code in /shared).
final class ConvoyStore: ObservableObject {
    static let shared = ConvoyStore()

    @Published private(set) var state: ConvoyState
    /// How far along the route each car is drawn, by car id; changes animated so the cars glide.
    @Published private(set) var carMeters: [String: Double] = [:]
    private var watcher: Watcher?

    private init() {
        let convoy = ConvoySession.shared
        state = convoy.current()
        convoy.start()
        watcher = convoy.watch { [weak self] newState in
            // The shared code reports from a background thread; the screen updates on the main one.
            DispatchQueue.main.async {
                guard let self else { return }
                self.state = newState
                // Only the cars' places animate, so they glide instead of jumping while the rest of
                // the screen (buttons included) changes at once.
                let places = Dictionary(newState.cars.map { ($0.id, $0.metersAlongRoute) }, uniquingKeysWith: { first, _ in first })
                withAnimation(.linear(duration: 0.9)) { self.carMeters = places }
            }
        }
    }

    deinit {
        watcher?.cancel()
    }
}
