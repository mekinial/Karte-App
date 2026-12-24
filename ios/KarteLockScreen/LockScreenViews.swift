import SwiftUI
import WidgetKit

extension ConvoyActivity.Tone {
    /// The phone's colours for the convoy (Brand.swift), all dark enough for white on top.
    var color: Color {
        switch self {
        case .quiet: return Color(red: 0.373, green: 0.388, blue: 0.408)
        case .waiting: return Color(red: 0.184, green: 0.435, blue: 0.839)
        case .together: return Color(red: 0.118, green: 0.478, blue: 0.235)
        case .split: return Color(red: 0.776, green: 0.157, blue: 0.157)
        }
    }

    /// On the Dynamic Island's black: brighter.
    var onBlack: Color {
        switch self {
        case .quiet: return Color(white: 0.75)
        case .waiting: return Color(red: 0.55, green: 0.74, blue: 1)
        case .together: return Color(red: 0.36, green: 0.84, blue: 0.54)
        case .split: return Color(red: 1, green: 0.54, blue: 0.5)
        }
    }

    var symbol: String {
        switch self {
        case .split: return "exclamationmark.triangle.fill"
        case .waiting: return "person.2.fill"
        default: return "car.2.fill"
        }
    }
}

/// The drive on the lock screen: the next turn with the convoy under it, or how the convoy is doing.
struct ConvoyLockScreenView: View {
    let state: ConvoyActivity.ContentState
    /// Nothing heard from the app for a while (it was closed).
    var stale = false

    var body: some View {
        HStack(spacing: 14) {
            Image(systemName: stale ? "car.2.fill" : state.turn?.symbol ?? state.tone.symbol)
                .font(.system(size: 26, weight: .bold))
                .foregroundStyle(.white)
                .frame(width: 56, height: 56)
                .background(stale ? ConvoyActivity.Tone.quiet.color : state.tone.color, in: Circle())
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                if stale {
                    Text("Open Karte to see the convoy").font(.headline)
                    Text(state.title).font(.subheadline).foregroundStyle(.secondary)
                } else if let turn = state.turn {
                    if !turn.distance.isEmpty { Text(turn.distance).font(.title2.bold()).monospacedDigit() }
                    Text(turn.words).font(.headline).lineLimit(2)
                    Text(state.status).font(.subheadline).foregroundStyle(.secondary)
                } else {
                    Text(state.status).font(.title3.bold())
                    Text(state.title).font(.subheadline).foregroundStyle(.secondary)
                }
            }
            .lineLimit(1)
            .minimumScaleFactor(0.8)
            Spacer(minLength: 0)
        }
        .padding(16)
        .accessibilityElement(children: .combine)
    }
}

/// Your next meet, in the shape of each place a widget can go.
struct NextMeetView: View {
    @Environment(\.widgetFamily) private var family
    let meet: NextMeets.Item?
    let now: Date
    /// The screenshot run draws it inside the app, where there's no widget family.
    var shape: WidgetFamily?

    var body: some View {
        switch shape ?? family {
        case .accessoryInline:
            // One line beside the date.
            Text(meet.map { "\($0.when(now)) · \($0.title)" } ?? "No meets coming up")
        case .accessoryRectangular:
            VStack(alignment: .leading, spacing: 0) {
                if let meet {
                    Text(meet.when(now)).font(.headline).widgetAccentable()
                    Text(meet.title).font(.subheadline)
                    Text(meet.place).font(.subheadline).foregroundStyle(.secondary)
                } else {
                    Text("Karte").font(.headline).widgetAccentable()
                    Text("No meets coming up").font(.subheadline)
                }
            }
            .lineLimit(1)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        default:
            VStack(alignment: .leading, spacing: 4) {
                Image(systemName: "car.2.fill")
                    .font(.system(size: 15, weight: .bold))
                    .foregroundStyle(Color(red: 0.929, green: 0.91, blue: 0.847))
                    .frame(width: 34, height: 34)
                    // Pine and ivory: the convoy's green is kept for a drive that is together.
                    .background(meet == nil ? ConvoyActivity.Tone.quiet.color : Color(red: 0.09, green: 0.239, blue: 0.169), in: Circle())
                    .accessibilityHidden(true)
                Spacer(minLength: 4)
                if let meet {
                    Text(meet.when(now)).font(.subheadline.weight(.semibold)).foregroundStyle(.secondary).lineLimit(1)
                    Text(meet.title).font(.headline).lineLimit(2)
                    Text(meet.place).font(.footnote).foregroundStyle(.secondary).lineLimit(1)
                } else {
                    Text("No meets coming up").font(.headline)
                    Text("Open Karte to plan one").font(.footnote).foregroundStyle(.secondary)
                }
            }
            .minimumScaleFactor(0.8)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        }
    }
}
