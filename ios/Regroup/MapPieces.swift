import MapKit
import Shared
import SwiftUI
import UIKit

/// The map's colours, the same as on Android (RoadMap3D.kt's MapColors).
enum MapInk {
    static let route = Color(red: 0x2B / 255, green: 0xD4 / 255, blue: 0x6E / 255)
    static let routeCasing = Color(red: 0x0B / 255, green: 0x3D / 255, blue: 0x1E / 255)
    static let spread = Color(red: 0xF2 / 255, green: 0xA9 / 255, blue: 0x3B / 255)
    static let spreadCasing = Color(red: 0x5A / 255, green: 0x3A / 255, blue: 0x00 / 255)
    static let driven = Color(red: 0x9A / 255, green: 0xA0 / 255, blue: 0xA6 / 255)

    static func emoji(_ kind: MarkerKind) -> String {
        if kind == MarkerKind.meetingPoint { return "📍" }
        if kind == MarkerKind.fuel { return "⛽" }
        if kind == MarkerKind.finish { return "🏁" }
        return "☕"
    }

    static func coordinate(_ point: LatLng) -> CLLocationCoordinate2D {
        CLLocationCoordinate2D(latitude: point.lat, longitude: point.lng)
    }
}

/// A route line: a darker casing under a bright line, so it reads over 3D buildings.
struct RouteLine: MapContent {
    let points: [CLLocationCoordinate2D]
    let color: Color
    let casing: Color
    let width: CGFloat

    var body: some MapContent {
        if points.count >= 2 {
            MapPolyline(coordinates: points)
                .stroke(casing.opacity(0.7), style: StrokeStyle(lineWidth: width + 4, lineCap: .round, lineJoin: .round))
            MapPolyline(coordinates: points)
                .stroke(color, style: StrokeStyle(lineWidth: width, lineCap: .round, lineJoin: .round))
        }
    }
}

/// A small triangle pointing up.
struct Triangle: Shape {
    func path(in rect: CGRect) -> Path {
        Path { p in
            p.move(to: CGPoint(x: rect.midX, y: rect.minY))
            p.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY))
            p.addLine(to: CGPoint(x: rect.minX, y: rect.maxY))
            p.closeSubpath()
        }
    }
}

/// A pin for the meeting point, a stop or the finish: an emoji on a white disc, pointing at the spot.
struct PlaceMarker: View {
    let kind: MarkerKind

    var body: some View {
        VStack(spacing: -1) {
            Text(MapInk.emoji(kind))
                .font(.system(size: 15))
                .frame(width: 30, height: 30)
                .background(Circle().fill(.white))
            Triangle().fill(.white).frame(width: 10, height: 7).rotationEffect(.degrees(180))
        }
        .shadow(color: .black.opacity(0.3), radius: 2, y: 1)
        .accessibilityHidden(true)
    }
}

/// A car on the map: the driver's initial in their colour, ringed in white, with an arrowhead
/// turned the way the car is driving (none while gathering, when the cars are parked).
struct CarBadge: View {
    let initial: String
    let color: Color
    let big: Bool
    /// Degrees clockwise from the top of the screen, or nil for no arrow.
    let pointing: Double?

    var body: some View {
        let size: CGFloat = big ? 30 : 26
        ZStack {
            if let pointing {
                Triangle()
                    .fill(color)
                    .overlay(Triangle().stroke(.white, lineWidth: 1.5))
                    .frame(width: 14, height: 10)
                    .offset(y: -size / 2 - 6)
                    .rotationEffect(.degrees(pointing))
            }
            Circle()
                .fill(color)
                .overlay(Circle().stroke(.white, lineWidth: 2.5))
                .frame(width: size, height: size)
            Text(initial)
                .font(.system(size: big ? 14 : 12, weight: .bold))
                .foregroundStyle(.white)
        }
        .frame(width: size + 26, height: size + 26)
        .shadow(color: .black.opacity(0.3), radius: 2, y: 1)
    }
}

/// A still map of a meet's route with its markers, for the meet list and the meet page.
/// A tinted box shows until the picture is ready.
struct RoutePreview: View {
    let meet: Meet
    let height: CGFloat
    @Environment(\.colorScheme) private var scheme
    @State private var picture: UIImage?

    var body: some View {
        GeometryReader { geo in
            ZStack {
                Rectangle().fill(Color(.secondarySystemFill))
                if let picture {
                    Image(uiImage: picture).resizable().scaledToFill()
                }
            }
            .task(id: "\(meet.id)|\(scheme == .dark)|\(Int(geo.size.width))") {
                picture = await RoutePictures.picture(of: meet, size: geo.size, dark: scheme == .dark)
            }
        }
        .frame(height: height)
        .clipped()
        .accessibilityElement()
        .accessibilityLabel("Map of the route")
    }
}

/// Draws and keeps the route pictures, so scrolling back up the list doesn't draw them again.
@MainActor
enum RoutePictures {
    private static let cache = NSCache<NSString, UIImage>()

    static func picture(of meet: Meet, size: CGSize, dark: Bool) async -> UIImage? {
        guard size.width > 10, size.height > 10 else { return nil }
        let key = "\(meet.id)|\(meet.path.count)|\(meet.stops.count)|\(dark)|\(Int(size.width))x\(Int(size.height))" as NSString
        if let kept = cache.object(forKey: key) { return kept }
        let points = meet.route.points.map(MapInk.coordinate)
        guard points.count >= 2 else { return nil }

        // The route with a margin round it, and extra room at the top for the markers' pins.
        var rect = MKMapRect.null
        for p in points {
            let m = MKMapPoint(p)
            rect = rect.union(MKMapRect(x: m.x, y: m.y, width: 1, height: 1))
        }
        let padX = rect.width * 0.14 + 400
        let padY = rect.height * 0.14 + 400
        rect = MKMapRect(x: rect.minX - padX, y: rect.minY - padY * 2.2, width: rect.width + padX * 2, height: rect.height + padY * 3.2)

        let options = MKMapSnapshotter.Options()
        options.size = size
        options.region = MKCoordinateRegion(rect)
        options.traitCollection = UITraitCollection(userInterfaceStyle: dark ? .dark : .light)
        let config = MKStandardMapConfiguration(emphasisStyle: .muted)
        config.pointOfInterestFilter = .excludingAll
        options.preferredConfiguration = config

        guard let snap = try? await MKMapSnapshotter(options: options).start() else { return nil }
        let picture = UIGraphicsImageRenderer(size: size).image { _ in
            snap.image.draw(at: .zero)
            let line = UIBezierPath()
            for (i, p) in points.enumerated() {
                let at = snap.point(for: p)
                if i == 0 { line.move(to: at) } else { line.addLine(to: at) }
            }
            line.lineCapStyle = .round
            line.lineJoinStyle = .round
            UIColor(MapInk.routeCasing).withAlphaComponent(0.7).setStroke()
            line.lineWidth = 7
            line.stroke()
            UIColor(MapInk.route).setStroke()
            line.lineWidth = 4
            line.stroke()
            for marker in meet.routeMarkers {
                drawPin(MapInk.emoji(marker.kind), at: snap.point(for: MapInk.coordinate(marker.location)))
            }
        }
        cache.setObject(picture, forKey: key)
        return picture
    }

    /// A white disc with an emoji, its point on the spot.
    private static func drawPin(_ emoji: String, at spot: CGPoint) {
        let r: CGFloat = 12
        let centre = CGPoint(x: spot.x, y: spot.y - r - 6)
        let pin = UIBezierPath(arcCenter: centre, radius: r, startAngle: 0, endAngle: .pi * 2, clockwise: true)
        let tip = UIBezierPath()
        tip.move(to: CGPoint(x: spot.x - 5, y: centre.y + r - 2))
        tip.addLine(to: spot)
        tip.addLine(to: CGPoint(x: spot.x + 5, y: centre.y + r - 2))
        tip.close()
        let ctx = UIGraphicsGetCurrentContext()
        ctx?.saveGState()
        ctx?.setShadow(offset: CGSize(width: 0, height: 1), blur: 3, color: UIColor.black.withAlphaComponent(0.3).cgColor)
        UIColor.white.setFill()
        pin.fill()
        tip.fill()
        ctx?.restoreGState()
        let text = NSAttributedString(string: emoji, attributes: [.font: UIFont.systemFont(ofSize: 13)])
        let s = text.size()
        text.draw(at: CGPoint(x: centre.x - s.width / 2, y: centre.y - s.height / 2))
    }
}
