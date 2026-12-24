import Foundation
import Shared

/// Keeps SwiftUI in step with the shared list of meets and the connection (MeetStore in /shared).
final class MeetsObserver: ObservableObject {
    static let shared = MeetsObserver()

    @Published private(set) var meets: [Meet] = []
    @Published private(set) var account: Account
    /// Bumped whenever an opened invite link's check starts or ends, so a meet's page updates its words.
    @Published private(set) var linkChecks = 0
    private var watchers: [Watcher] = []

    private init() {
        meets = MeetStore.shared.current()
        account = MeetStore.shared.currentAccount()
        watchers = [
            MeetStore.shared.watch { [weak self] newMeets in
                DispatchQueue.main.async {
                    self?.meets = newMeets
                    MeetReminders.sync() // keeps reminders in step with your answers
                    let ids = newMeets.map(\.id)
                    // Empty only before the meets are loaded: that says nothing about which are gone.
                    if !ids.isEmpty { Task { await RoutePictureFiles.shared.keepOnly(ids) } }
                    WidgetMeets.sync()
                }
            },
            MeetStore.shared.watchAccount { [weak self] newAccount in
                DispatchQueue.main.async { self?.account = newAccount }
            },
            MeetStore.shared.watchLinks { [weak self] in
                DispatchQueue.main.async { self?.linkChecks += 1 }
            },
        ]
    }

    deinit { watchers.forEach { $0.cancel() } }
}
