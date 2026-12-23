import Shared
import UIKit

/// The pictures on the CarPlay buttons and the turn card, drawn large and plain to be read at a glance.
enum CarPlayPictures {
    /// A round button on the map: white on near-black, readable over the day and the night map.
    static func mapButton(_ symbol: String, label: String) -> UIImage {
        let picture = round(size: 44, fill: UIColor(red: 0.12, green: 0.14, blue: 0.16, alpha: 1)) { bounds in
            draw(symbol, points: 20, color: .white, in: bounds)
        }
        picture.accessibilityLabel = label
        return picture
    }

    /// The call's emoji on a round badge, in the report grid (as on Android Auto).
    static func call(_ call: CarCall) -> UIImage {
        round(size: 60, fill: MapInk.ui(call.color)) { bounds in
            let text = NSAttributedString(string: call.emoji, attributes: [.font: UIFont.systemFont(ofSize: 32)])
            let size = text.size()
            text.draw(at: CGPoint(x: bounds.midX - size.width / 2, y: bounds.midY - size.height / 2))
        }
    }

    /// The next turn, white: the turn card always has one of the convoy's strong colours behind it.
    static func turn(_ turn: Turn) -> UIImage {
        UIGraphicsImageRenderer(size: CGSize(width: 50, height: 50)).image { context in
            draw(turn.symbol, points: 34, color: .white, in: context.format.bounds)
        }
    }

    private static func round(size: CGFloat, fill: UIColor, content: (CGRect) -> Void) -> UIImage {
        UIGraphicsImageRenderer(size: CGSize(width: size, height: size)).image { context in
            let bounds = context.format.bounds
            fill.setFill()
            context.cgContext.fillEllipse(in: bounds)
            content(bounds)
        }
    }

    private static func draw(_ symbol: String, points: CGFloat, color: UIColor, in bounds: CGRect) {
        let weight = UIImage.SymbolConfiguration(pointSize: points, weight: .bold)
        guard let image = UIImage(systemName: symbol, withConfiguration: weight)?.withTintColor(color, renderingMode: .alwaysOriginal) else { return }
        image.draw(at: CGPoint(x: bounds.midX - image.size.width / 2, y: bounds.midY - image.size.height / 2))
    }
}
