import Shared
import SwiftUI
import UserNotifications

@main
struct RegroupApp: App {
    @StateObject private var router = Router()

    init() {
        MeetStore.shared.load(nowEpochMs: Int64(Date().timeIntervalSince1970 * 1000))
        // Signs in as a guest the first time, then loads shared meets.
        // The screenshot tests run with practice meets only, so they never make accounts in the real backend.
        if ProcessInfo.processInfo.environment["REGROUP_PRACTICE_ONLY"] != "1" {
            MeetStore.shared.connect()
        }
        UNUserNotificationCenter.current().delegate = ReminderTapHandler.shared
    }

    var body: some Scene {
        WindowGroup {
            NavigationStack(path: $router.path) {
                MeetListView()
                    .navigationDestination(for: Screen.self) { route in
                        switch route {
                        case .meet(let id): MeetDetailView(meetId: id)
                        case .convoy: ConvoyView()
                        case .createMeet: CreateMeetView()
                        case .pastDrives: PastDrivesView()
                        }
                    }
            }
            .environmentObject(router)
            .tint(Brand.green)
            // Lets the screenshot test take the same pictures in dark mode.
            .preferredColorScheme(ProcessInfo.processInfo.environment["REGROUP_DARK"] == "1" ? .dark : nil)
            // Invite links look like karte://meet/<id>.
            .onOpenURL { url in
                guard url.scheme == "karte", url.host == "meet" else { return }
                let id = url.lastPathComponent
                // A shared meet may still be loading; its page waits for it.
                router.path = [.meet(id)]
            }
        }
    }
}

/// The screens the phone can push.
enum Screen: Hashable {
    case meet(String)
    case convoy
    case createMeet
    case pastDrives
}

final class Router: ObservableObject {
    @Published var path: [Screen] = []
}
