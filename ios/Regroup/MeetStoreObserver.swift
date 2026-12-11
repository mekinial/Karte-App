import Foundation
import Shared

/// Keeps SwiftUI in step with the shared list of meets (MeetStore in /shared).
final class MeetsObserver: ObservableObject {
    static let shared = MeetsObserver()

    @Published private(set) var meets: [Meet] = []
    private var watcher: Watcher?

    private init() {
        meets = MeetStore.shared.current()
        watcher = MeetStore.shared.watch { [weak self] newMeets in
            DispatchQueue.main.async { self?.meets = newMeets }
        }
    }

    deinit { watcher?.cancel() }
}
