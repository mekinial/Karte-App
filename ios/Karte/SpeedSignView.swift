import Shared
import UIKit

/// The speed limit where you are, as the road sign it is, with your own speed beside it (red when you're
/// over), as on Android (SpeedSignView.kt). In the corner of the convoy map, on the phone and CarPlay
/// alike; hidden when the limit isn't known.
final class SpeedSignView: UIView {
    private static let disc: CGFloat = 56
    private static let pill = CGSize(width: 74, height: 44) // room for three figures, so it never changes width
    static let size = CGSize(width: disc / 2 + pill.width + 4, height: disc + 4)

    private var sign: SpeedSign?

    override init(frame: CGRect) {
        super.init(frame: CGRect(origin: .zero, size: Self.size))
        isOpaque = false
        isHidden = true
        isUserInteractionEnabled = false
        isAccessibilityElement = true
        contentMode = .redraw
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("not used") }

    func show(_ new: SpeedSign?) {
        guard new != sign else { return }
        sign = new
        isHidden = new == nil
        accessibilityLabel = new?.spoken
        setNeedsDisplay()
    }

    override func draw(_ rect: CGRect) {
        guard let sign, let context = UIGraphicsGetCurrentContext() else { return }
        let disc = Self.disc, middle = disc / 2
        // Your speed, tucked behind the sign.
        let pill = CGRect(x: disc / 2, y: middle - Self.pill.height / 2, width: Self.pill.width, height: Self.pill.height)
        let centre = disc + (pill.maxX - disc) / 2 - 1
        shadowed(context) {
            MapInk.ui(sign.isOver ? "#C62828" : "#121B17").setFill()
            UIBezierPath(roundedRect: pill, cornerRadius: pill.height / 2).fill()
        }
        draw("\(sign.speedKmh)", at: CGPoint(x: centre, y: middle - 5), size: 21, color: .white)
        draw("km/h", at: CGPoint(x: centre, y: middle + 11), size: 10.5, color: UIColor(white: 1, alpha: 0.9))
        // The sign.
        let circle = CGRect(x: 0, y: 0, width: disc, height: disc)
        shadowed(context) {
            MapInk.ui("#D32F2F").setFill()
            UIBezierPath(ovalIn: circle).fill()
        }
        UIColor.white.setFill()
        UIBezierPath(ovalIn: circle.insetBy(dx: 6, dy: 6)).fill()
        draw("\(sign.limitKmh)", at: CGPoint(x: middle, y: middle), size: sign.limitKmh >= 100 ? 19 : 23, color: MapInk.ui("#121B17"))
    }

    private func shadowed(_ context: CGContext, _ fill: () -> Void) {
        context.saveGState()
        context.setShadow(offset: CGSize(width: 0, height: 1.5), blur: 2, color: UIColor(white: 0, alpha: 0.3).cgColor)
        fill()
        context.restoreGState()
    }

    private func draw(_ text: String, at centre: CGPoint, size: CGFloat, color: UIColor) {
        let words = NSAttributedString(string: text, attributes: [
            .font: UIFont.monospacedDigitSystemFont(ofSize: size, weight: .bold), .foregroundColor: color,
        ])
        let box = words.size()
        words.draw(at: CGPoint(x: centre.x - box.width / 2, y: centre.y - box.height / 2))
    }
}
