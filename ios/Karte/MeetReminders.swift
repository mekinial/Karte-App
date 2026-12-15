import Foundation
import Shared
import UIKit
import UserNotifications

/// Reminders an hour before meets you're going to, scheduled on this phone (no push service).
/// `sync()` runs whenever the meet list changes: it replaces this app's pending meet reminders
/// with the current list from the shared `Reminders`.
enum MeetReminders {
    private static let prefix = "meet-"
    private static let sentKey = "meetRemindersSent"

    /// Asks for notifications the first time you say you're going.
    static func askIfNeeded() {
        let center = UNUserNotificationCenter.current()
        center.getNotificationSettings { settings in
            guard settings.authorizationStatus == .notDetermined else { return }
            center.requestAuthorization(options: [.alert, .sound]) { granted, _ in
                if granted { sync() }
            }
        }
    }

    static func sync() {
        // Offline, the list holds only practice meets; syncing then would cancel shared meets' reminders.
        let account = MeetStore.shared.currentAccount()
        guard account.online || account.deleted else { return }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let defaults = UserDefaults.standard
        let sent = Set(defaults.stringArray(forKey: sentKey) ?? [])
        let due = Reminders.shared.dueNow(nowEpochMs: nowMs, alreadySent: sent)
        // Reminders sent straight away (the meet is under an hour off) are remembered, so they buzz once.
        defaults.set(Array(Reminders.shared.sentAfter(due: due, alreadySent: sent, nowEpochMs: nowMs)), forKey: sentKey)
        let center = UNUserNotificationCenter.current()
        center.getPendingNotificationRequests { pending in
            let old = pending.map(\.identifier).filter { $0.hasPrefix(prefix) }
            center.removePendingNotificationRequests(withIdentifiers: old)
            for reminder in due {
                let content = UNMutableNotificationContent()
                content.title = reminder.title
                content.body = reminder.text
                content.sound = .default
                content.userInfo = ["meetId": reminder.meetId]
                let seconds = max(1, Double(reminder.atEpochMs - nowMs) / 1000)
                let trigger = UNTimeIntervalNotificationTrigger(timeInterval: seconds, repeats: false)
                center.add(UNNotificationRequest(identifier: prefix + reminder.meetId, content: content, trigger: trigger))
            }
        }
    }
}

/// Shows reminders while the app is open, and opens the meet when one is tapped
/// (through the meet's karte://meet/<id> link; no token is needed for a meet already in your list).
final class ReminderTapHandler: NSObject, UNUserNotificationCenterDelegate {
    static let shared = ReminderTapHandler()

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .sound])
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        if let id = response.notification.request.content.userInfo["meetId"] as? String,
           let url = URL(string: "karte://meet/\(id)") {
            DispatchQueue.main.async { UIApplication.shared.open(url) }
        }
        completionHandler()
    }
}
