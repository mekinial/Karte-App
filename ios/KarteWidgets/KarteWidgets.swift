import ActivityKit
import SwiftUI
import WidgetKit

@main
struct KarteWidgetBundle: WidgetBundle {
    var body: some Widget {
        NextMeetWidget()
        ConvoyActivityWidget()
    }
}

/// Your next meet, on the lock screen or the home screen. The convoy itself is on the Live Activity:
/// iOS lets a widget change only now and then, too slowly for a drive.
struct NextMeetWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: NextMeets.widgetKind, provider: NextMeetProvider()) { entry in
            NextMeetView(meet: entry.meet, now: entry.date)
                .containerBackground(.background, for: .widget)
                .widgetURL(entry.meet.flatMap { URL(string: "karte://meet/\($0.id)") })
        }
        .configurationDisplayName("Next meet")
        .description("When and where your next meet starts.")
        .supportedFamilies([.accessoryRectangular, .accessoryInline, .systemSmall, .systemMedium])
    }
}

struct NextMeetEntry: TimelineEntry {
    let date: Date
    let meet: NextMeets.Item?
}

struct NextMeetProvider: TimelineProvider {
    func placeholder(in context: Context) -> NextMeetEntry { Self.sample }

    func getSnapshot(in context: Context, completion: @escaping (NextMeetEntry) -> Void) {
        let now = Date()
        let mine = NextMeetEntry(date: now, meet: NextMeets.load().next(at: now))
        completion(context.isPreview && mine.meet == nil ? Self.sample : mine)
    }

    /// Saved by the app when your meets change; in between only "tomorrow" becomes "today", and a meet goes by.
    func getTimeline(in context: Context, completion: @escaping (Timeline<NextMeetEntry>) -> Void) {
        let meets = NextMeets.load()
        let now = Date()
        let times = [now] + meets.changes(after: now)
        completion(Timeline(entries: times.map { NextMeetEntry(date: $0, meet: meets.next(at: $0)) }, policy: .atEnd))
    }

    private static var sample: NextMeetEntry {
        let now = Date()
        let morning = Calendar.current.date(bySettingHour: 7, minute: 0, second: 0, of: now.addingTimeInterval(86_400)) ?? now
        return NextMeetEntry(date: now, meet: .init(id: "", title: "Sunday run", place: "Marina Bay car park", startsAt: morning))
    }
}

/// The convoy on the lock screen and in the Dynamic Island, from Start convoy until it ends.
struct ConvoyActivityWidget: Widget {
    private static let link = URL(string: "karte://convoy")

    var body: some WidgetConfiguration {
        ActivityConfiguration(for: ConvoyActivity.self) { context in
            ConvoyLockScreenView(state: context.state, stale: context.isStale)
                .widgetURL(Self.link)
        } dynamicIsland: { context in
            let state = context.state
            let symbol = state.turn?.symbol ?? state.tone.symbol
            return DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    Image(systemName: symbol)
                        .font(.system(size: 28, weight: .bold))
                        .foregroundStyle(state.tone.onBlack)
                        .frame(width: 44, height: 44)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    Text(state.turn?.distance ?? "").font(.title2.bold()).monospacedDigit().lineLimit(1).minimumScaleFactor(0.7)
                }
                DynamicIslandExpandedRegion(.bottom) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(state.turn?.words ?? state.status).font(.headline).lineLimit(2)
                        Text(state.turn == nil ? state.title : state.status)
                            .font(.subheadline).foregroundStyle(.secondary).lineLimit(1)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
            } compactLeading: {
                Image(systemName: symbol).foregroundStyle(state.tone.onBlack)
            } compactTrailing: {
                let distance = state.turn?.distance ?? ""
                Text(distance.isEmpty ? state.short : distance).font(.footnote.weight(.semibold)).monospacedDigit().foregroundStyle(state.tone.onBlack)
            } minimal: {
                Image(systemName: symbol).foregroundStyle(state.tone.onBlack)
            }
            .widgetURL(Self.link)
        }
    }
}
