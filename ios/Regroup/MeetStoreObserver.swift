import Foundation
import Shared

/// Keeps SwiftUI in step with the shared list of meets and the connection (MeetStore in /shared).
final class MeetsObserver: ObservableObject {
    static let shared = MeetsObserver()

    @Published private(set) var meets: [Meet] = []
    @Published private(set) var account: Account
    private var watchers: [Watcher] = []

    private init() {
        meets = MeetStore.shared.current()
        account = MeetStore.shared.currentAccount()
        watchers = [
            MeetStore.shared.watch { [weak self] newMeets in
                DispatchQueue.main.async {
                    self?.meets = newMeets
                    MeetReminders.sync() // keeps reminders in step with your answers
                }
            },
            MeetStore.shared.watchAccount { [weak self] newAccount in
                DispatchQueue.main.async { self?.account = newAccount }
            },
        ]
    }

    deinit { watchers.forEach { $0.cancel() } }
}
