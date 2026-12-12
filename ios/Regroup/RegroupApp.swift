import Shared
import SwiftUI
import UIKit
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
        // Start times move in 15-minute steps in every time picker, as on Android (StartTimes in shared).
        UIDatePicker.appearance().minuteInterval = Int(StartTimes.shared.STEP_MINUTES)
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
            // Invite links look like karte://meet/<id>?t=<token>. The shared code checks the token;
            // the meet's page waits for it (or says the link is wrong).
            .onOpenURL { url in
                guard let id = MeetStore.shared.openLink(link: url.absoluteString) else { return }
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
