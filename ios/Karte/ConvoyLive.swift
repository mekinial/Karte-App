import ActivityKit
import Combine
import Shared
import UIKit
import WidgetKit

/// Keeps the convoy on the lock screen and in the Dynamic Island (a Live Activity) from Start convoy
/// until it ends: the next turn, and how the convoy is doing. iOS only lets it appear while the app is
/// open; after that it follows along in the background for as long as Karte uses the location.
@MainActor
final class ConvoyLive {
    static let shared = ConvoyLive()

    /// Often enough for "350 m", without waking the lock screen for every metre.
    private static let atMostEvery: TimeInterval = 2
    /// Without word from the app for this long (it was closed), the lock screen says to open Karte.
    private static let staleAfter: TimeInterval = 5 * 60

    private var activity: Activity<ConvoyActivity>?
    /// The convoy (its meet) that was swiped off the lock screen: it stays off until another one starts.
    private var dismissed: String?
    private var shown: ConvoyActivity.ContentState?
    private var sentAt = Date.distantPast
    private var guidance = TurnByTurn.Guidance()
    private var watcher: Watcher?
    private var watchers = Set<AnyCancellable>()
    /// Updates go out one after the other, so an old one can't land last.
    private var sending: Task<Void, Never>?
    private var again: Task<Void, Never>?
    private var heartbeat: Task<Void, Never>?

    private init() {}

    func start() {
        guard watcher == nil else { return }
        // Left on the lock screen from before the app was closed: that convoy isn't followed any more.
        for old in Activity<ConvoyActivity>.activities {
            Task { await old.end(nil, dismissalPolicy: .immediate) }
        }
        // The shared code reports from a background thread.
        watcher = ConvoySession.shared.watch { @Sendable _ in
            Task { @MainActor in ConvoyLive.shared.refresh() }
        }
        TurnByTurn.shared.$guidance.receive(on: DispatchQueue.main).sink { [weak self] in
            self?.guidance = $0
            self?.refresh()
        }.store(in: &watchers)
        // Started from the car with the phone locked: it appears once Karte is opened.
        NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification).sink { [weak self] _ in
            self?.refresh()
        }.store(in: &watchers)
    }

    private func refresh() {
        guard ConvoySession.shared.isAnyRunning() else {
            end()
            return
        }
        let next = content(ConvoySession.shared.current())
        guard let activity else {
            begin(next)
            return
        }
        guard activity.activityState == .active || activity.activityState == .stale else {
            self.activity = nil
            heartbeat?.cancel()
            dismissed = ConvoySession.shared.startedMeetId()
            return
        }
        guard next != shown else { return }
        let wait = Self.atMostEvery - Date().timeIntervalSince(sentAt)
        if wait > 0 {
            guard again == nil else { return }
            again = Task { [weak self] in
                try? await Task.sleep(nanoseconds: UInt64(wait * 1_000_000_000))
                self?.again = nil
                self?.refresh()
            }
            return
        }
        send(next, to: activity)
    }

    private func begin(_ content: ConvoyActivity.ContentState) {
        guard dismissed != ConvoySession.shared.startedMeetId(), UIApplication.shared.applicationState == .active, ActivityAuthorizationInfo().areActivitiesEnabled else { return }
        activity = try? Activity.request(attributes: ConvoyActivity(), content: Self.fresh(content))
        guard activity != nil else { return }
        shown = content
        sentAt = Date()
        heartbeat = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 60_000_000_000)
                guard !Task.isCancelled, let self, let activity = self.activity, let shown = self.shown else { return }
                // Nothing may have changed (parked together), but the app is still there.
                self.send(shown, to: activity)
            }
        }
    }

    private func send(_ content: ConvoyActivity.ContentState, to activity: Activity<ConvoyActivity>) {
        shown = content
        sentAt = Date()
        let before = sending
        sending = Task {
            await before?.value
            await activity.update(Self.fresh(content))
        }
    }

    private func end() {
        dismissed = nil
        heartbeat?.cancel()
        heartbeat = nil
        guard let ending = activity, var last = shown else { return }
        activity = nil
        shown = nil
        last.status = "Convoy ended"
        last.short = "Ended"
        last.tone = .quiet
        last.turn = nil
        let content = ActivityContent(state: last, staleDate: nil)
        let before = sending
        sending = Task {
            await before?.value
            await ending.end(content, dismissalPolicy: .after(Date().addingTimeInterval(60)))
        }
    }

    private static func fresh(_ content: ConvoyActivity.ContentState) -> ActivityContent<ConvoyActivity.ContentState> {
        ActivityContent(state: content, staleDate: Date().addingTimeInterval(staleAfter))
    }

    private func content(_ state: ConvoyState) -> ConvoyActivity.ContentState {
        let distance = guidance.hasTurn && !guidance.arrived ? guidance.distanceToTurn : ""
        return ConvoyActivity.ContentState(
            title: state.title,
            status: LocationNotice.shared.convoyNow(state: state),
            short: LocationNotice.shared.chip(state: state, distanceToTurn: "") ?? state.shortStatus,
            tone: Self.tone(state.tone),
            turn: guidance.hasTurn ? .init(symbol: guidance.symbol, distance: distance, words: guidance.instruction) : nil
        )
    }

    private static func tone(_ tone: ConvoyTone) -> ConvoyActivity.Tone {
        switch tone {
        case .waiting: return .waiting
        case .together: return .together
        case .split: return .split
        default: return .quiet
        }
    }
}

/// Hands your next meets to the widget whenever the list changes.
enum WidgetMeets {
    static func sync() {
        // Offline, the list may be missing meets: keep what the widget has (as MeetReminders does).
        let account = MeetStore.shared.currentAccount()
        guard account.online || account.deleted else { return }
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        let meets = Glance.companion.nextMeets(meets: MeetStore.shared.current(), now: now).prefix(10)
        let next = NextMeets(items: meets.map {
            .init(id: $0.id, title: $0.title, place: $0.meetingPoint.name, startsAt: Date(timeIntervalSince1970: TimeInterval($0.startsAtEpochMs) / 1000))
        })
        if next.save() { WidgetCenter.shared.reloadTimelines(ofKind: NextMeets.widgetKind) }
    }
}
