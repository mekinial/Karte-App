import Foundation
import Shared
import SwiftUI

/// Keeps the phone screen in step with the shared convoy (the Kotlin code in /shared).
final class ConvoyStore: ObservableObject {
    static let shared = ConvoyStore()

    @Published private(set) var state: ConvoyState
    private var watcher: Watcher?

    private init() {
        let convoy = ConvoySession.shared
        state = convoy.current()
        convoy.start()
        watcher = convoy.watch { [weak self] newState in
            // The shared code reports from a background thread; the screen updates on the main one.
            DispatchQueue.main.async {
                guard let self else { return }
                // The map glides the cars to their new places itself (ConvoyMap.swift).
                self.state = newState
            }
        }
    }

    deinit {
        watcher?.cancel()
    }
}
