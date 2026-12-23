import Foundation

/// The meets you're going to, as the app last knew them, for the widget. They go through a folder only
/// Karte's app and widget can read (an App Group); nothing is sent anywhere.
struct NextMeets: Codable, Equatable {
    struct Item: Codable, Equatable {
        let id: String
        let title: String
        let place: String
        let startsAt: Date

        /// "Tomorrow 7 am", "Sat 9 Jan 7 am", as the app says it.
        func when(_ now: Date, calendar: Calendar = .current) -> String {
            let days = calendar.dateComponents([.day], from: calendar.startOfDay(for: now), to: calendar.startOfDay(for: startsAt)).day ?? 0
            let day: String
            switch days {
            case 0: day = "Today"
            case 1: day = "Tomorrow"
            case -1: day = "Yesterday"
            default: day = Self.text(startsAt, "EEE d MMM", calendar)
            }
            let onTheHour = calendar.component(.minute, from: startsAt) == 0
            return "\(day) \(Self.text(startsAt, onTheHour ? "h a" : "h:mm a", calendar).lowercased())"
        }

        private static func text(_ date: Date, _ format: String, _ calendar: Calendar) -> String {
            let formatter = DateFormatter()
            formatter.locale = Locale(identifier: "en_GB")
            formatter.timeZone = calendar.timeZone
            formatter.amSymbol = "am"
            formatter.pmSymbol = "pm"
            formatter.dateFormat = format
            return formatter.string(from: date)
        }
    }

    var items: [Item] = []

    static let group = "group.com.mekinial.karte"
    static let widgetKind = "com.mekinial.karte.next-meet"
    private static let key = "nextMeets"
    /// A meet stays this long after its start: people run late.
    static let late: TimeInterval = 60 * 60

    /// The meet to show at [now].
    func next(at now: Date) -> Item? {
        items.filter { $0.startsAt.addingTimeInterval(Self.late) > now }.min { $0.startsAt < $1.startsAt }
    }

    /// When the widget's words change by themselves: at midnight, and when a meet has gone by.
    func changes(after now: Date, calendar: Calendar = .current) -> [Date] {
        let midnights = (1...7).compactMap { calendar.date(byAdding: .day, value: $0, to: calendar.startOfDay(for: now)) }
        let gone = items.map { $0.startsAt.addingTimeInterval(Self.late) }.filter { $0 > now }
        return Array(Set(midnights + gone)).sorted()
    }

    static func load() -> NextMeets {
        guard let data = UserDefaults(suiteName: group)?.data(forKey: key) else { return NextMeets() }
        return (try? JSONDecoder().decode(NextMeets.self, from: data)) ?? NextMeets()
    }

    /// True when it's different from what was saved.
    func save() -> Bool {
        guard self != Self.load(), let data = try? JSONEncoder().encode(self) else { return false }
        UserDefaults(suiteName: Self.group)?.set(data, forKey: Self.key)
        return true
    }
}
