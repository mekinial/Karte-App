import Shared
import SwiftUI
import UIKit

/// Karte's look on iPhone, matching Android's Theme.kt: road-sign green for "together" and the main
/// actions, amber for "watch the gap", red for "someone's cut off". Each colour has a light and a
/// dark version, so the app follows the phone's dark mode (a lot of meets happen at night).
enum Brand {
    static let green = dynamic(light: 0x1E7A3C, dark: 0x5CD68A)
    /// Text on a filled green button: white on the dark green, dark green on the bright night green
    /// (white on bright green fails contrast). Matches Android's onPrimary.
    static let onGreen = dynamic(light: 0xFFFFFF, dark: 0x00391A)
    static let greenSoft = dynamic(light: 0xCFF0D9, dark: 0x0F5A2B)
    static let onGreenSoft = dynamic(light: 0x00391A, dark: 0xCFF0D9)
    /// Each of these gives the white text on it at least 4.5:1, day and night.
    static let together = dynamic(light: 0x1E7A3C, dark: 0x1C8442)
    /// Behind small white text ("You're going"): 5.4:1 in both modes. Matches Android's togetherPill.
    static let togetherPill = dynamic(light: 0x1E7A3C, dark: 0x1E7A3C)
    static let gathering = dynamic(light: 0x2F6FD6, dark: 0x2F6FD6)
    static let spread = dynamic(light: 0xB86E00, dark: 0xC77D0A)
    /// Behind the white "✓ Maybe" (5.5:1).
    static let maybe = dynamic(light: 0x9A5B00, dark: 0x9A5B00)
    /// Small print over the map panel: the system's grey is too faint there (4.5:1 needed).
    static let quietText = dynamic(light: 0x55595E, dark: 0xC2C7CC)
    /// Red words ("End convoy", what's wrong): brighter at night, to read on dark. Matches Android's error colour.
    static let redText = dynamic(light: 0xC62828, dark: 0xFF8A80)
    static let cutOff = dynamic(light: 0xC62828, dark: 0xD23C3C)
    static let ended = dynamic(light: 0x5F6368, dark: 0x4A4F55)
    static let warningSurface = dynamic(light: 0xFFF1D6, dark: 0x3A2C0F)
    static let onWarning = dynamic(light: 0x5A3A00, dark: 0xFFD98A)

    private static func dynamic(light: UInt32, dark: UInt32) -> Color {
        Color(UIColor { $0.userInterfaceStyle == .dark ? UIColor(hex: dark) : UIColor(hex: light) })
    }
}

private extension UIColor {
    convenience init(hex: UInt32) {
        self.init(
            red: CGFloat((hex >> 16) & 0xFF) / 255,
            green: CGFloat((hex >> 8) & 0xFF) / 255,
            blue: CGFloat(hex & 0xFF) / 255,
            alpha: 1
        )
    }
}

/// The day of a meet as a small calendar tile: "MON / 14 / Dec".
struct DateTile: View {
    let meet: Meet

    var body: some View {
        let date = Date(timeIntervalSince1970: TimeInterval(meet.startsAtEpochMs) / 1000)
        VStack(spacing: 0) {
            Text(date.formatted(.dateTime.weekday(.abbreviated)).uppercased())
                .font(.caption2.bold())
            Text(date.formatted(.dateTime.day()))
                .font(.system(size: 24, weight: .black, design: .rounded))
            Text(date.formatted(.dateTime.month(.abbreviated)))
                .font(.caption2)
        }
        .foregroundStyle(Brand.onGreenSoft)
        .frame(width: 54)
        .padding(.vertical, 7)
        .background(Brand.greenSoft, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }
}

/// A small rounded tag: "You're going", "Full", "Practice".
struct Pill: View {
    let text: String
    var fill: Color = Color(.secondarySystemFill)
    var ink: Color = .secondary
    var outlined = false

    var body: some View {
        Text(text)
            .font(.caption.weight(.semibold))
            .foregroundStyle(ink)
            .padding(.horizontal, 9)
            .padding(.vertical, 4)
            .background {
                if outlined {
                    Capsule().stroke(ink.opacity(0.5), lineWidth: 1)
                } else {
                    Capsule().fill(fill)
                }
            }
    }
}

/// A driver's initials in a circle, coloured by name so each driver keeps their colour.
struct Initials: View {
    let name: String
    var size: CGFloat = 34

    private static let palette: [UInt32] = [0x1E7A3C, 0x2F6FD6, 0x9C4DCC, 0xB86E00, 0x00838F, 0xC2185B, 0x5D4037]

    var body: some View {
        // A steady hash (Swift's own changes each launch), so colours stay the same.
        let hash = name.lowercased().unicodeScalars.reduce(UInt32(7)) { ($0 &* 31) &+ $1.value }
        let hex = Self.palette[Int(hash % UInt32(Self.palette.count))]
        let letters = name.split(separator: " ").prefix(2).compactMap(\.first).map { String($0).uppercased() }.joined()
        Text(letters.isEmpty ? "?" : letters)
            .font(.system(size: size * 0.38, weight: .bold))
            .foregroundStyle(.white)
            .frame(width: size, height: size)
            .background(Color(UIColor(hex: hex)), in: Circle())
    }
}

/// The route as a line of stops, the same dots-on-a-road idea as the icon.
struct RouteTimeline: View {
    let start: String
    let stops: [String]
    let finish: String

    var body: some View {
        let places = [start] + stops + [finish]
        VStack(alignment: .leading, spacing: 0) {
            ForEach(Array(places.enumerated()), id: \.offset) { index, name in
                let first = index == 0
                let last = index == places.count - 1
                HStack(alignment: .top, spacing: 12) {
                    VStack(spacing: 0) {
                        Circle()
                            .fill(last ? Color.primary : Brand.green)
                            .frame(width: first || last ? 14 : 10, height: first || last ? 14 : 10)
                            .frame(width: 16)
                        if !last {
                            Rectangle().fill(Brand.green.opacity(0.35)).frame(width: 3, height: 30)
                        }
                    }
                    VStack(alignment: .leading, spacing: 1) {
                        Text(first ? "MEET AT" : last ? "FINISH" : "STOP")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(.secondary)
                        Text(name).lineLimit(1)
                    }
                    .offset(y: -3)
                }
            }
        }
    }
}
