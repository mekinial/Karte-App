import Shared
import SwiftUI
import UIKit

/// Karte's look on iPhone, Deep Pine, matching Android's Theme.kt (docs/DESIGN.md): pine and ivory, quiet
/// surfaces, hairlines instead of shadows. Colour is kept for the convoy: green "together", amber "watch
/// the gap", red "someone's cut off", blue you. Each colour has a light and a dark version, so the app
/// follows the phone's dark mode (a lot of meets happen at night).
enum Brand {
    /// The main buttons, links and what is chosen: pine by day, ivory at night.
    static let accent = dynamic(light: 0x173D2B, dark: 0xEDE8D8)
    static let onAccent = dynamic(light: 0xFFFFFF, dark: 0x142019)
    static let soft = dynamic(light: 0xE2E8DD, dark: 0x22332A)
    static let onSoft = dynamic(light: 0x173D2B, dark: 0xEDE8D8)
    /// Behind every screen, and the cards and panels on it.
    static let paper = dynamic(light: 0xF5F4EE, dark: 0x0A110E)
    static let surface = dynamic(light: 0xFFFFFF, dark: 0x121B17)
    /// Quick calls, small figures, text fields.
    static let quiet = dynamic(light: 0xEAEAE1, dark: 0x1D2823)
    static let ink = dynamic(light: 0x142019, dark: 0xF0F1EA)
    static let hairline = dynamic(light: 0xDCDDD3, dark: 0x27332D)
    /// Round a button that isn't filled.
    static let outline = dynamic(light: 0xB9BFB8, dark: 0x46524B)
    /// A switch that is on (its knob is white, so not ivory).
    static let toggle = dynamic(light: 0x173D2B, dark: 0x4F8067)
    /// The directions card, dark by day too.
    static let night = Color(UIColor(hex: 0x121B17))
    static let nightLine = Color(UIColor(hex: 0x27332D))
    static let nightQuiet = Color(UIColor(hex: 0xA2ADA5))
    static let ivory = Color(UIColor(hex: 0xF0F1EA))
    /// Directions: your blue, on the dark card.
    static let directions = Color(UIColor(hex: 0x9CC2FF))
    /// Each of these gives the white text on it at least 4.5:1, day and night.
    static let together = dynamic(light: 0x1E7A3C, dark: 0x1C8442)
    /// Behind small white text ("You're going"): 5.4:1 in both modes. Matches Android's togetherPill.
    static let togetherPill = dynamic(light: 0x1E7A3C, dark: 0x1E7A3C)
    /// The same green as words, brighter at night.
    static let togetherText = dynamic(light: 0x1E7A3C, dark: 0x5CD68A)
    static let gathering = dynamic(light: 0x2F6FD6, dark: 0x2F6FD6)
    static let spread = dynamic(light: 0xB86E00, dark: 0xC77D0A)
    /// Behind the white "✓ Maybe" (5.5:1).
    static let maybe = dynamic(light: 0x9A5B00, dark: 0x9A5B00)
    static let quietText = dynamic(light: 0x56615A, dark: 0xA2ADA5)
    /// Red words ("End convoy", what's wrong): brighter at night, to read on dark. Matches Android's error colour.
    static let redText = dynamic(light: 0xC62828, dark: 0xFF8A80)
    static let cutOff = dynamic(light: 0xC62828, dark: 0xD23C3C)
    static let ended = dynamic(light: 0x5F6368, dark: 0x4A4F55)
    static let warningSurface = dynamic(light: 0xFFF1D6, dark: 0x3A2C0F)
    static let onWarning = dynamic(light: 0x5A3A00, dark: 0xFFD98A)

    /// One corner for what you tap, one for what holds things.
    static let control = RoundedRectangle(cornerRadius: 12, style: .continuous)
    static let panel = RoundedRectangle(cornerRadius: 20, style: .continuous)

    /// Instrument Sans (SemiBold), for titles only: what is read while driving stays in the phone's own font.
    static func title(_ size: CGFloat, _ style: Font.TextStyle = .headline) -> Font {
        .custom(titleFont, size: size, relativeTo: style)
    }

    /// The same on the trip picture, whose size never changes.
    static func recap(_ size: CGFloat) -> Font { .custom(titleFont, fixedSize: size) }

    private static let titleFont = "InstrumentSans-Regular"

    /// The same font in the navigation bar, large and small.
    static func dressNavigationBar() {
        func font(_ size: CGFloat, _ style: UIFont.TextStyle) -> UIFont {
            UIFontMetrics(forTextStyle: style).scaledFont(for: UIFont(name: titleFont, size: size) ?? .systemFont(ofSize: size, weight: .semibold))
        }
        UINavigationBar.appearance().largeTitleTextAttributes = [.font: font(33, .largeTitle)]
        UINavigationBar.appearance().titleTextAttributes = [.font: font(17, .headline)]
    }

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

/// The one main action of a screen: filled with pine by day, ivory at night.
struct MainButtonStyle: ButtonStyle {
    var fill = Brand.accent
    var ink = Brand.onAccent

    func makeBody(configuration: Configuration) -> some View { KarteButton(configuration: configuration, fill: fill, ink: ink, line: nil) }
}

/// Any other action beside it: a thin line, and the text's own colour.
struct LineButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View { KarteButton(configuration: configuration, fill: .clear, ink: Brand.ink, line: Brand.outline) }
}

private struct KarteButton: View {
    let configuration: ButtonStyleConfiguration
    let fill: Color
    let ink: Color
    let line: Color?
    @Environment(\.isEnabled) private var enabled

    var body: some View {
        configuration.label
            .font(.body.weight(.semibold))
            .foregroundStyle(ink)
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
            .frame(minHeight: 44)
            .background(fill, in: Brand.control)
            .overlay { if let line { Brand.control.strokeBorder(line, lineWidth: 1) } }
            .contentShape(Brand.control)
            .opacity(enabled ? (configuration.isPressed ? 0.7 : 1) : 0.4)
    }
}

extension View {
    /// A card or panel: its surface with a thin line round it, in place of a shadow.
    func panel(_ fill: Color = Brand.surface, line: Color? = Brand.hairline) -> some View {
        background(fill, in: Brand.panel).overlay { if let line { Brand.panel.strokeBorder(line, lineWidth: 1) } }
    }

    /// A list or form on Karte's own background.
    func onPaper() -> some View {
        scrollContentBackground(.hidden).background(Brand.paper.ignoresSafeArea())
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
                .font(Brand.title(25, .title2))
            Text(date.formatted(.dateTime.month(.abbreviated)))
                .font(.caption2)
        }
        .foregroundStyle(Brand.onSoft)
        .frame(width: 54)
        .padding(.vertical, 7)
        .background(Brand.soft, in: Brand.control)
    }
}

/// A small rounded tag: "You're going", "Full", "Practice".
struct Pill: View {
    let text: String
    var fill: Color = Brand.quiet
    var ink: Color = Brand.quietText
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

/// A driver's initials in a circle, coloured by name so each driver keeps their colour (deep tones: the bright ones are the convoy's).
struct Initials: View {
    let name: String
    var size: CGFloat = 34

    private static let palette: [UInt32] = [0x2F5D4A, 0x3E5C76, 0x6B4E71, 0x87573A, 0x3F6266, 0x7A4B52, 0x5E5A3E]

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
                            .fill(last ? Brand.ink : Brand.accent)
                            .frame(width: first || last ? 14 : 10, height: first || last ? 14 : 10)
                            .frame(width: 16)
                        if !last {
                            Rectangle().fill(Brand.accent.opacity(0.35)).frame(width: 3, height: 30)
                        }
                    }
                    VStack(alignment: .leading, spacing: 1) {
                        Text(first ? "MEET AT" : last ? "FINISH" : "STOP")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(Brand.quietText)
                        Text(name).lineLimit(1)
                    }
                    .offset(y: -3)
                }
            }
        }
    }
}
