import Shared
import SwiftUI
import UIKit
import UserNotifications

@main
struct KarteApp: App {
    @StateObject private var router = Router()

    init() {
        OfflineMaps.shared.load()
        MeetStore.shared.load(nowEpochMs: Int64(Date().timeIntervalSince1970 * 1000))
        // Signs in as a guest the first time, then loads shared meets.
        // The screenshot tests run with practice meets only, so they never make accounts in the real backend.
        if ProcessInfo.processInfo.environment["KARTE_PRACTICE_ONLY"] != "1" {
            MeetStore.shared.connect()
        }
        WarningVoice.shared.start() // says the driving warnings of whatever convoy runs
        ConvoyLive.shared.start() // and keeps it on the lock screen
        UNUserNotificationCenter.current().delegate = ReminderTapHandler.shared
        // Start times move in 15-minute steps in every time picker, as on Android (StartTimes in shared).
        Brand.dressNavigationBar()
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
            .tint(Brand.accent)
            // Lets the screenshot test take the same pictures in dark mode.
            .preferredColorScheme(ProcessInfo.processInfo.environment["KARTE_DARK"] == "1" ? .dark : nil)
            // The iPhone CI checks the sign-in's Keychain steps inside the signed app (KeychainCheck in shared).
            .overlay(alignment: .top) {
                if ProcessInfo.processInfo.environment["KARTE_KEYCHAIN_CHECK"] == "1" {
                    Text(KeychainCheck.shared.run())
                        .padding()
                        .background(.yellow)
                }
            }
            .overlay { if LockScreenPreview.on { LockScreenPreview() } }
            // Invite links look like karte://meet/<id>?t=<token>. The shared code checks the token;
            // the meet's page waits for it (or says the link is wrong).
            // karte://convoy is a tap on the convoy on the lock screen (ConvoyLive).
            .onOpenURL { url in
                if url.scheme == "karte", url.host == "convoy" {
                    if !ConvoySession.shared.isAnyRunning() { router.path = [] } else if router.path.last != .convoy { router.path = [.convoy] }
                    return
                }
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
