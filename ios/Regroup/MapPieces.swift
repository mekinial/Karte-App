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
        if kind == MarkerKind.police { return "🚓" }
        if kind == MarkerKind.hazard { return "⚠️" }
        if kind == MarkerKind.accident { return "💥" }
        if kind == MarkerKind.roadworks { return "🚧" }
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

    /// How far right of the badge's frame edge a name starts: just past the circle's right side.
    static func labelOffset(big: Bool) -> CGFloat {
        let size: CGFloat = big ? 30 : 26
        return (size + 26) / 2 + size / 2 + 4
    }
}

/// A car's name on the convoy map, beside its badge, readable over any map colour.
struct CarName: View {
    let text: String

    var body: some View {
        Text(text)
            .font(.caption.weight(.semibold))
            .foregroundStyle(.primary)
            .lineLimit(1)
            .fixedSize()
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(.regularMaterial, in: Capsule())
    }
}

/// A small map of a meet's route with its markers, for the meet list and the meet page. It can't be
/// moved, and taps go through to the row or page that holds it. (A live map rather than a still
/// picture: MKMapSnapshotter came back empty on the test iPhone.)
struct RoutePreview: View {
    let meet: Meet
    let height: CGFloat

    var body: some View {
        let points = meet.route.points.map(MapInk.coordinate)
        Map(initialPosition: .rect(Self.frame(points)), interactionModes: []) {
            RouteLine(points: points, color: MapInk.route, casing: MapInk.routeCasing, width: 4)
            ForEach(Array(meet.routeMarkers.enumerated()), id: \.offset) { _, marker in
                Annotation(marker.name, coordinate: MapInk.coordinate(marker.location), anchor: .bottom) {
                    PlaceMarker(kind: marker.kind).scaleEffect(0.8, anchor: .bottom)
                }
                .annotationTitles(.hidden)
            }
        }
        .mapStyle(.standard(emphasis: .muted, pointsOfInterest: .excludingAll))
        .frame(height: height)
        .allowsHitTesting(false)
        .accessibilityElement()
        .accessibilityLabel("Map of the route")
    }

    /// The route with a margin round it, and extra room at the top for the markers' pins.
    private static func frame(_ points: [CLLocationCoordinate2D]) -> MKMapRect {
        var rect = MKMapRect.null
        for p in points {
            let m = MKMapPoint(p)
            rect = rect.union(MKMapRect(x: m.x, y: m.y, width: 1, height: 1))
        }
        if rect.isNull { return MKMapRect.world }
        let padX = rect.width * 0.14 + 400
        let padY = rect.height * 0.14 + 400
        return MKMapRect(x: rect.minX - padX, y: rect.minY - padY * 2.2, width: rect.width + padX * 2, height: rect.height + padY * 3.2)
    }
}
