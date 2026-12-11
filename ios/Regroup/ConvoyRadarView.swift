import Shared
import UIKit

/// Shown on the CarPlay screen behind the buttons.
final class ConvoyRadarViewController: UIViewController {
    private let radarView = ConvoyRadarView()

    override func loadView() {
        view = radarView
    }

    func update(_ state: ConvoyState) {
        radarView.state = state
    }
}

/// Draws the convoy as a simple "radar": a vertical line with the leader at the top and
/// every car placed by its distance along the route. Cut-off cars are red.
/// A real map (from a navigation SDK or MapKit snapshots) can replace this later.
final class ConvoyRadarView: UIView {
    var state: ConvoyState? {
        didSet { setNeedsDisplay() }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = UIColor(white: 0.07, alpha: 1)
        contentMode = .redraw
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) is not used")
    }

    override func draw(_ rect: CGRect) {
        guard let state, let context = UIGraphicsGetCurrentContext() else { return }
        // The safe area leaves out the parts CarPlay covers with its own bars.
        let area = bounds.inset(by: safeAreaInsets).insetBy(dx: 16, dy: 16)

        let titleAttributes: [NSAttributedString.Key: Any] = [
            .font: UIFont.boldSystemFont(ofSize: 18),
            .foregroundColor: state.isTogether ? UIColor.systemGreen : UIColor.systemRed,
        ]
        (state.statusTitle as NSString).draw(at: CGPoint(x: area.minX, y: area.minY), withAttributes: titleAttributes)

        let cars = state.carsInOrder
        guard let leader = cars.first, let last = cars.last else { return }
        let span = max(leader.metersAlongRoute - last.metersAlongRoute, state.maxGapMeters * 2)
        let x = area.minX + area.width * 0.35
        let top = area.minY + 44
        let bottom = area.maxY - 12

        context.setStrokeColor(UIColor.gray.cgColor)
        context.setLineWidth(4)
        context.move(to: CGPoint(x: x, y: top))
        context.addLine(to: CGPoint(x: x, y: bottom))
        context.strokePath()

        let nameAttributes: [NSAttributedString.Key: Any] = [
            .font: UIFont.systemFont(ofSize: 16, weight: .semibold),
            .foregroundColor: UIColor.white,
        ]
        let gapAttributes: [NSAttributedString.Key: Any] = [
            .font: UIFont.systemFont(ofSize: 13),
            .foregroundColor: UIColor.lightGray,
        ]
        let cutOff = state.cutOffIds

        var previous: (y: CGFloat, meters: Double)?
        for car in cars {
            let fraction = (leader.metersAlongRoute - car.metersAlongRoute) / span
            let y = top + CGFloat(fraction) * (bottom - top)
            if let previous {
                let gap = ConvoyKt.formatDistance(meters: previous.meters - car.metersAlongRoute)
                (gap as NSString).draw(at: CGPoint(x: x - 90, y: (previous.y + y) / 2 - 8), withAttributes: gapAttributes)
            }
            let dot = CGRect(x: x - 10, y: y - 10, width: 20, height: 20)
            context.setFillColor((cutOff.contains(car.id) ? UIColor.systemRed : UIColor.systemGreen).cgColor)
            context.fillEllipse(in: dot)
            (car.driver as NSString).draw(at: CGPoint(x: x + 22, y: y - 10), withAttributes: nameAttributes)
            previous = (y, car.metersAlongRoute)
        }
    }
}
