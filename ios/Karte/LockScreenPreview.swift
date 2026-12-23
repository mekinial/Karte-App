import SwiftUI
import WidgetKit

/// For the screenshot run only (KARTE_WIDGET_PREVIEW=1): the lock screen pieces side by side, with made-up
/// meets, as a test can't add a widget to the simulator's lock screen.
struct LockScreenPreview: View {
    static let on = ProcessInfo.processInfo.environment["KARTE_WIDGET_PREVIEW"] == "1"

    private let now = Date()
    private var meet: NextMeets.Item {
        let morning = Calendar.current.date(bySettingHour: 7, minute: 0, second: 0, of: now.addingTimeInterval(86_400)) ?? now
        return .init(id: "", title: "Sunday run to Changi Village", place: "Marina Bay car park", startsAt: morning)
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text("Widget: lock screen").font(.caption)
                NextMeetView(meet: meet, now: now, shape: .accessoryInline)
                NextMeetView(meet: meet, now: now, shape: .accessoryRectangular).frame(width: 172, height: 72)
                Text("Widget: home screen").font(.caption)
                HStack(spacing: 14) {
                    square(meet)
                    square(nil)
                }
                Text("During the drive").font(.caption)
                drive("Together · 3rd of 6", .together, turn: .init(symbol: "arrow.turn.up.right", distance: "350 m", words: "Turn right onto Raffles Avenue"))
                drive("1 car cut off", .split)
                drive("Gathering · 3 of 6 here", .waiting)
                drive("", .quiet, stale: true)
            }
            .padding(16)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color(.systemGroupedBackground))
    }

    private func square(_ meet: NextMeets.Item?) -> some View {
        NextMeetView(meet: meet, now: now, shape: .systemSmall)
            .padding(16)
            .frame(width: 158, height: 158)
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
    }

    private func drive(_ status: String, _ tone: ConvoyActivity.Tone, turn: ConvoyActivity.ContentState.Turn? = nil, stale: Bool = false) -> some View {
        ConvoyLockScreenView(state: .init(title: "Sunday run to Changi Village", status: status, short: "", tone: tone, turn: turn), stale: stale)
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
    }
}
