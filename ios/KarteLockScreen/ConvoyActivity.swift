import ActivityKit
import Foundation

/// What the lock screen and the Dynamic Island show while a convoy runs. In both the app, which fills it
/// in (ConvoyLive.swift), and the widget extension, which draws it. Anyone can read a locked phone, so
/// it never names the other drivers.
struct ConvoyActivity: ActivityAttributes {
    struct ContentState: Codable, Hashable {
        /// The meet's name.
        var title: String
        /// "Together · 3rd of 6", "1 car cut off".
        var status: String
        /// The same in two or three words, for the Dynamic Island.
        var short: String
        var tone: Tone
        /// While Karte's directions are on: the next turn's SF Symbol, "350 m" and "Turn right onto Raffles Avenue".
        var turn: Turn?

        struct Turn: Codable, Hashable {
            var symbol: String
            var distance: String
            var words: String
        }
    }

    /// Blue waiting, green together, red split, grey for none. The words always say it too.
    enum Tone: String, Codable {
        case quiet, waiting, together, split
    }
}
