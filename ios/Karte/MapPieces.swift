import CoreLocation
import MapLibre
import Shared
import SwiftUI
import UIKit

/// The map's look, the same as on Android (RoadMap3D.kt): MapLibre (open source) drawing
/// OpenFreeMap's vector tiles, which are free and need no account or key, in Karte's own day and
/// night styles. The style files are the Android app's (app/src/main/assets/map, built by
/// tools/map-style/build-styles.mjs), copied into the iPhone app when it is built.
enum MapInk {
    static let route = "#2BD46E"
    static let routeCasing = "#0B3D1E"
    static let spread = "#F2A93B"
    static let spreadCasing = "#5A3A00"
    static let me = "#2F6FD6"
    static let together = "#1E9E4F"
    static let cutOff = "#D93A3A"
    static let quiet = "#9AA0A6"
    static let kerb = "#E0342B"

    static func styleURL(dark: Bool) -> URL? {
        let name = dark ? "karte-night" : "karte-day"
        // While a map is saved for offline, every map uses the tiles it was saved with (OfflineRoute in shared).
        return OfflineMaps.pinnedStyle(name) ?? Bundle.main.url(forResource: name, withExtension: "json")
    }

    static func ui(_ hex: String) -> UIColor {
        let value = UInt32(hex.dropFirst(), radix: 16) ?? 0
        return UIColor(
            red: CGFloat((value >> 16) & 0xFF) / 255,
            green: CGFloat((value >> 8) & 0xFF) / 255,
            blue: CGFloat(value & 0xFF) / 255,
            alpha: 1
        )
    }

    static func coordinate(_ point: LatLng) -> CLLocationCoordinate2D {
        CLLocationCoordinate2D(latitude: point.lat, longitude: point.lng)
    }

    // MARK: Map layers, shared by every map in the app

    /// A line, or nothing when there aren't two points to join.
    static func line(_ points: [CLLocationCoordinate2D]) -> MLNShape {
        guard points.count >= 2 else { return MLNShapeCollectionFeature(shapes: []) }
        var coordinates = points
        return MLNPolylineFeature(coordinates: &coordinates, count: UInt(coordinates.count))
    }

    /// Several separate lines (the corners), as one shape.
    static func lines(_ lines: [[LatLng]]) -> MLNShape {
        let features: [MLNShape] = lines.filter { $0.count >= 2 }.map { points in
            var coordinates = points.map(coordinate)
            return MLNPolylineFeature(coordinates: &coordinates, count: UInt(coordinates.count))
        }
        return MLNShapeCollectionFeature(shapes: features)
    }

    /// Red-and-white kerbs on the corners, as on a race track: a white line with red dashes over it, a
    /// little wider than the route [routeWidth] drawn on top, so the stripes show along both its edges.
    static func addKerbLayers(_ style: MLNStyle, id: String, source: MLNSource, routeWidth: Double) {
        let white = MLNLineStyleLayer(identifier: "\(id)-white", source: source)
        white.lineColor = NSExpression(forConstantValue: UIColor.white)
        white.lineWidth = zoomWidth(routeWidth + 12)
        white.lineJoin = NSExpression(forConstantValue: "round")
        let red = MLNLineStyleLayer(identifier: "\(id)-red", source: source)
        red.lineColor = NSExpression(forConstantValue: ui(kerb))
        red.lineWidth = zoomWidth(routeWidth + 12)
        red.lineDashPattern = NSExpression(forConstantValue: [0.5, 0.5])
        red.lineJoin = NSExpression(forConstantValue: "round")
        style.addLayer(white)
        style.addLayer(red)
    }

    /// How big the cars are drawn: smaller zoomed out, where they'd cover the road, and a little under
    /// full size close up, so the road and the cars around them stay visible (as on Android).
    static func carScale() -> NSExpression {
        NSExpression(
            format: "mgl_interpolate:withCurveType:parameters:stops:($zoomLevel, 'linear', nil, %@)",
            [11: 0.55, 15: 0.72, 18: 0.85] as NSDictionary
        )
    }

    /// A line [width] at street level (zoom 15), thinner zoomed out and bolder close up, as navigation apps draw the route.
    static func zoomWidth(_ width: Double) -> NSExpression {
        NSExpression(
            format: "mgl_interpolate:withCurveType:parameters:stops:($zoomLevel, 'exponential', 1.5, %@)",
            [10: width * 0.45, 15: width, 18: width * 1.9] as NSDictionary
        )
    }

    /// A road line with a darker casing under it, so it reads over busy streets and 3D buildings. With a
    /// [glow] strength, a soft blurred halo of the same colour spreads under it (the convoy map's route).
    /// Returns the two layers (casing, line), already added to the style.
    @discardableResult
    static func addRouteLayers(_ style: MLNStyle, id: String, source: MLNSource, color: String, casing: String, width: Double, glow: Double? = nil) -> (MLNLineStyleLayer, MLNLineStyleLayer) {
        if let glow {
            let halo = MLNLineStyleLayer(identifier: "\(id)-glow", source: source)
            halo.lineColor = NSExpression(forConstantValue: ui(color))
            halo.lineWidth = zoomWidth(width + DrivingMap.shared.GLOW_EXTRA_WIDTH)
            halo.lineBlur = zoomWidth(DrivingMap.shared.GLOW_BLUR)
            halo.lineOpacity = NSExpression(forConstantValue: glow)
            round(halo)
            style.addLayer(halo)
        }
        let under = MLNLineStyleLayer(identifier: "\(id)-casing", source: source)
        under.lineColor = NSExpression(forConstantValue: ui(casing))
        under.lineWidth = zoomWidth(width + 4)
        under.lineOpacity = NSExpression(forConstantValue: 0.85)
        round(under)
        let top = MLNLineStyleLayer(identifier: id, source: source)
        top.lineColor = NSExpression(forConstantValue: ui(color))
        top.lineWidth = zoomWidth(width)
        round(top)
        style.addLayer(under)
        style.addLayer(top)
        return (under, top)
    }

    static func round(_ layer: MLNLineStyleLayer) {
        layer.lineCap = NSExpression(forConstantValue: "round")
        layer.lineJoin = NSExpression(forConstantValue: "round")
    }

    /// A few famous landmarks' names, faint, for while the convoy drives (the shop and building names are
    /// hidden then). Starts hidden; the convoy map shows it on the road. As on Android (RoadMap3D.kt).
    static func addLandmarks(_ style: MLNStyle, dark: Bool) {
        guard let tiles = style.source(withIdentifier: "openmaptiles") else { return }
        let d = DrivingMap.shared
        let layer = MLNSymbolStyleLayer(identifier: d.LANDMARKS_LAYER, source: tiles)
        layer.sourceLayerIdentifier = "poi"
        layer.minimumZoomLevel = 13
        layer.predicate = NSPredicate(format: "class IN %@ AND rank <= %d", d.landmarkClasses, Int(d.LANDMARK_MAX_RANK))
        layer.text = NSExpression(format: "mgl_coalesce({name_en, name})")
        layer.textFontNames = NSExpression(forConstantValue: ["Noto Sans Italic"])
        layer.textFontSize = NSExpression(forConstantValue: 12)
        layer.maximumTextWidth = NSExpression(forConstantValue: 9)
        layer.textColor = NSExpression(forConstantValue: ui(d.landmarkTextColor(dark: dark)))
        layer.textHaloColor = NSExpression(forConstantValue: ui(d.landmarkHaloColor(dark: dark)))
        layer.textHaloWidth = NSExpression(forConstantValue: 1.5)
        layer.textOpacity = NSExpression(forConstantValue: d.LANDMARK_TEXT_OPACITY)
        layer.isVisible = false
        style.addLayer(layer)
    }

    /// Raises the style's buildings into 3D, unless the style already does.
    static func addBuildings3D(_ style: MLNStyle, dark: Bool) {
        guard style.layer(withIdentifier: "building-3d") == nil, let tiles = style.source(withIdentifier: "openmaptiles") else { return }
        let layer = MLNFillExtrusionStyleLayer(identifier: "karte-buildings-3d", source: tiles)
        layer.sourceLayerIdentifier = "building"
        layer.minimumZoomLevel = 14
        layer.fillExtrusionColor = NSExpression(forConstantValue: ui(DrivingMap.shared.buildingColor(dark: dark)))
        layer.fillExtrusionHeight = NSExpression(forKeyPath: "render_height")
        layer.fillExtrusionBase = NSExpression(forKeyPath: "render_min_height")
        layer.fillExtrusionOpacity = NSExpression(forConstantValue: dark ? 0.9 : 0.8)
        style.addLayer(layer)
    }

    /// The meeting point, stops and finish (and reports on the road), each with its pin image.
    static func markers(_ markers: [RouteMarker], style: MLNStyle) -> MLNShapeCollectionFeature {
        let features: [MLNShape & MLNFeature] = markers.map { marker in
            let name = "marker-\(marker.kind.name)"
            if style.image(forName: name) == nil { style.setImage(markerImage(marker.kind), forName: name) }
            let feature = MLNPointFeature()
            feature.coordinate = coordinate(marker.location)
            feature.attributes = ["icon": name, "name": marker.name, "markerSize": marker.isSmall ? 0.7 : 1.0]
            return feature
        }
        return MLNShapeCollectionFeature(shapes: features)
    }

    static func markerLayer(id: String, source: MLNSource, scale: Double = 1) -> MLNSymbolStyleLayer {
        let layer = MLNSymbolStyleLayer(identifier: id, source: source)
        layer.iconImageName = NSExpression(forKeyPath: "icon")
        layer.iconScale = NSExpression(format: "%@ * markerSize", NSNumber(value: scale)) // a station on the way is smaller than the convoy's own stops
        layer.iconAnchor = NSExpression(forConstantValue: "bottom")
        layer.iconAllowsOverlap = NSExpression(forConstantValue: true)
        layer.iconIgnoresPlacement = NSExpression(forConstantValue: true)
        layer.iconPitchAlignment = NSExpression(forConstantValue: "viewport")
        return layer
    }

    /// Only the route and its markers: place names would crowd a small map.
    static func hidePlaceNames(_ style: MLNStyle, keeping prefix: String) {
        for layer in style.layers where layer is MLNSymbolStyleLayer && !layer.identifier.hasPrefix(prefix) {
            layer.isVisible = false
        }
    }

    /// What a small map of a route shows: the route on its corners, and its markers.
    static func addPreview(_ style: MLNStyle, points: [CLLocationCoordinate2D], bends: [[LatLng]], markers pinsAt: [RouteMarker]) {
        hidePlaceNames(style, keeping: "preview-")
        let route = MLNShapeSource(identifier: "preview-route", shape: line(points), options: nil)
        let pins = MLNShapeSource(identifier: "preview-markers", shape: markers(pinsAt, style: style), options: nil)
        let kerbs = MLNShapeSource(identifier: "preview-bends", shape: lines(bends), options: nil)
        style.addSource(route)
        style.addSource(pins)
        style.addSource(kerbs)
        addKerbLayers(style, id: "preview-bends", source: kerbs, routeWidth: 4)
        addRouteLayers(style, id: "preview-route", source: route, color: self.route, casing: routeCasing, width: 4)
        style.addLayer(markerLayer(id: "preview-markers", source: pins, scale: 0.75))
    }

    /// The smallest box round [points], or nil when there are none.
    static func bounds(_ points: [CLLocationCoordinate2D]) -> MLNCoordinateBounds? {
        guard let first = points.first else { return nil }
        var sw = first, ne = first
        for p in points {
            sw.latitude = min(sw.latitude, p.latitude); sw.longitude = min(sw.longitude, p.longitude)
            ne.latitude = max(ne.latitude, p.latitude); ne.longitude = max(ne.longitude, p.longitude)
        }
        // A single spot (or a very short route) still gets a street-sized box round it.
        let minSpan = 0.002
        if ne.latitude - sw.latitude < minSpan { sw.latitude -= minSpan / 2; ne.latitude += minSpan / 2 }
        if ne.longitude - sw.longitude < minSpan { sw.longitude -= minSpan / 2; ne.longitude += minSpan / 2 }
        return MLNCoordinateBounds(sw: sw, ne: ne)
    }

    // MARK: Pictures drawn on the map

    /// A pin for the meeting point, a stop or the finish: an ivory icon on a pine
    /// disc (amber: something to watch out for), ringed in ivory, pointing at the spot.
    static func markerImage(_ kind: MarkerKind) -> UIImage {
        let size: CGFloat = 40, tail: CGFloat = 7, r = size / 2
        return UIGraphicsImageRenderer(size: CGSize(width: size, height: size + tail)).image { ctx in
            let c = ctx.cgContext
            UIColor(white: 0, alpha: 0.2).setFill()
            c.fillEllipse(in: CGRect(x: 1, y: 2, width: size - 2, height: size - 2)) // shadow
            let ivory = ui(PinColors.shared.ICON)
            ivory.setFill()
            let point = UIBezierPath()
            point.move(to: CGPoint(x: r - 7, y: size - 9))
            point.addLine(to: CGPoint(x: r, y: size + tail - 1))
            point.addLine(to: CGPoint(x: r + 7, y: size - 9))
            point.close()
            point.fill()
            c.fillEllipse(in: CGRect(x: 2, y: 2, width: size - 4, height: size - 4))
            ui(kind.color).setFill()
            c.fillEllipse(in: CGRect(x: 4, y: 4, width: size - 8, height: size - 8))
            draw(kind.icon.symbol, points: 16, color: ivory, in: CGRect(x: 0, y: 0, width: size, height: size))
            text.draw(at: CGPoint(x: r - textSize.width / 2, y: r - textSize.height / 2), withAttributes: attributes)
        }
    }

    /// One of the system's symbols, in the middle of `bounds`.
    static func draw(_ symbol: String, points: CGFloat, color: UIColor, in bounds: CGRect) {
        let weight = UIImage.SymbolConfiguration(pointSize: points, weight: .bold)
        guard let image = UIImage(systemName: symbol, withConfiguration: weight)?.withTintColor(color, renderingMode: .alwaysOriginal) else { return }
        image.draw(at: CGPoint(x: bounds.midX - image.size.width / 2, y: bounds.midY - image.size.height / 2))
    }

    /// White chevrons along the road ahead, showing which way the convoy goes (pointing right, along the line).
    static func arrowImage() -> UIImage {
        let s: CGFloat = 14
        return UIGraphicsImageRenderer(size: CGSize(width: s, height: s)).image { _ in
            let path = UIBezierPath()
            path.move(to: CGPoint(x: s * 0.3, y: s * 0.2))
            path.addLine(to: CGPoint(x: s * 0.7, y: s * 0.5))
            path.addLine(to: CGPoint(x: s * 0.3, y: s * 0.8))
            path.lineWidth = 2.6
            path.lineCapStyle = .round
            path.lineJoinStyle = .round
            UIColor.white.setStroke()
            path.stroke()
        }
    }

    /// The pointer under a badge, turned the way the car drives.
    static func pointerImage(_ color: UIColor) -> UIImage {
        let s: CGFloat = 60, mid = s / 2
        return UIGraphicsImageRenderer(size: CGSize(width: s, height: s)).image { ctx in
            color.setFill()
            let head = UIBezierPath()
            head.move(to: CGPoint(x: mid, y: 0))
            head.addLine(to: CGPoint(x: mid - 13, y: 22))
            head.addLine(to: CGPoint(x: mid + 13, y: 22))
            head.close()
            head.fill()
            ctx.cgContext.fillEllipse(in: CGRect(x: mid - 11, y: mid - 11, width: 22, height: 22))
        }
    }

    /// You, watching with directions: a blue navigation arrow ringed in white, in a pale halo, pointing up.
    static func puckImage() -> UIImage {
        let s: CGFloat = 56, mid = s / 2
        func arrow(_ grow: CGFloat, _ dy: CGFloat) -> UIBezierPath {
            let p = UIBezierPath()
            p.move(to: CGPoint(x: mid, y: mid - (15 + grow) + dy))
            p.addLine(to: CGPoint(x: mid + 12 + grow, y: mid + 13 + grow + dy))
            p.addLine(to: CGPoint(x: mid, y: mid + 7 + grow * 0.4 + dy))
            p.addLine(to: CGPoint(x: mid - 12 - grow, y: mid + 13 + grow + dy))
            p.close()
            return p
        }
        return UIGraphicsImageRenderer(size: CGSize(width: s, height: s)).image { ctx in
            ui(me).withAlphaComponent(0.2).setFill()
            ctx.cgContext.fillEllipse(in: CGRect(x: mid - 27, y: mid - 27, width: 54, height: 54))
            UIColor(white: 0, alpha: 0.25).setFill()
            arrow(3, 1.5).fill()
            UIColor.white.setFill()
            arrow(3, 0).fill()
            ui(me).setFill()
            arrow(0, 0).fill()
        }
    }

    /// A round badge with the driver's initial, ringed in white, for a car whose look isn't known.
    static func badgeImage(_ color: UIColor, initial: String, big: Bool) -> UIImage {
        let r: CGFloat = big ? 15 : 13, s = r * 2 + 4, mid = s / 2
        return UIGraphicsImageRenderer(size: CGSize(width: s, height: s)).image { ctx in
            let c = ctx.cgContext
            UIColor(white: 0, alpha: 0.19).setFill()
            c.fillEllipse(in: CGRect(x: mid - r, y: mid - r + 1, width: r * 2, height: r * 2))
            UIColor.white.setFill()
            c.fillEllipse(in: CGRect(x: mid - r + 0.5, y: mid - r + 0.5, width: r * 2 - 1, height: r * 2 - 1))
            color.setFill()
            c.fillEllipse(in: CGRect(x: mid - r + 2.5, y: mid - r + 2.5, width: r * 2 - 5, height: r * 2 - 5))
            let text = initial as NSString
            let attributes: [NSAttributedString.Key: Any] = [
                .font: UIFont.systemFont(ofSize: big ? 15 : 13, weight: .bold),
                .foregroundColor: UIColor.white,
            ]
            let size = text.size(withAttributes: attributes)
            text.draw(at: CGPoint(x: mid - size.width / 2, y: mid - size.height / 2), withAttributes: attributes)
        }
    }

    /// A car in its own shape and colour (the picker's drawing), on a ring in its status colour when
    /// it needs attention: 52 points square, as on Android (CarIcons.mapIcon).
    static func carImage(_ look: CarLook, ring: String?) -> UIImage {
        MainActor.assumeIsolated {
            let ringColor = ring.map { Color(uiColor: ui($0)) }
            let picture = ZStack {
                if let ringColor {
                    Circle().fill(ringColor.opacity(0.26)).frame(width: 50, height: 50)
                    // Its meaning doesn't rest on the colour: thick for cut off, dashed for no signal or not here yet.
                    if ring == cutOff {
                        Circle().stroke(ringColor, lineWidth: 5).frame(width: 45.5, height: 45.5)
                    } else {
                        Circle().stroke(ringColor, style: StrokeStyle(lineWidth: 2.5, dash: ring == quiet ? [7, 5.57] : [])).frame(width: 48, height: 48)
                    }
                }
                CarTopView(look: look, size: 46)
            }
            .frame(width: 52, height: 52)
            let renderer = ImageRenderer(content: picture)
            renderer.scale = UIScreen.main.scale
            return renderer.uiImage ?? UIImage()
        }
    }
}

/// A small map of a meet's route with its markers, for the meet list and the meet page. It can't be
/// moved, and taps go through to the row or page that holds it. It's a still picture, drawn once in the
/// background and kept (RoutePictureFiles), as on Android: a live map in every row makes a list stutter.
/// Until it's ready the route is sketched without the map. Where a picture can't be made, a small live
/// map takes its place.
struct RoutePreview: View {
    let meet: Meet
    let height: CGFloat
    @Environment(\.colorScheme) private var scheme
    @State private var made: (key: String, image: UIImage?)?

    var body: some View {
        GeometryReader { box in
            let size = CGSize(width: box.size.width.rounded(.down), height: height)
            let key = RoutePictures.key(meet, size: size, dark: scheme == .dark)
            let result = made?.key == key ? made : nil
            ZStack {
                if let image = result?.image ?? RoutePictures.shared.ready(key) {
                    Image(uiImage: image).resizable().scaledToFill()
                        .overlay(alignment: .bottomTrailing) { MapCredit() }
                } else if result != nil {
                    PreviewMap(
                        points: meet.route.points.map(MapInk.coordinate),
                        bends: meet.route.bendLines,
                        markers: meet.routeMarkers,
                        dark: scheme == .dark
                    )
                } else {
                    RouteSketch(meet: meet)
                }
            }
            .frame(width: size.width, height: height)
            .clipped()
            .task(id: key) {
                guard size.width > 60 else { return } // not laid out yet
                let image = await RoutePictures.shared.picture(key, of: meet, size: size, dark: scheme == .dark)
                if !Task.isCancelled { made = (key, image) }
            }
        }
        .frame(height: height)
        .allowsHitTesting(false)
        .accessibilityElement()
        .accessibilityLabel("Map of the route")
    }
}

/// The credit the map's makers ask for, small and in the corner, as on Android's pictures: MapLibre's own runs right across the route.
private struct MapCredit: View {
    var body: some View {
        Text(verbatim: "© OpenFreeMap / OpenMapTiles / OpenStreetMap")
            .font(.system(size: 7))
            .foregroundStyle(.primary.opacity(0.75))
            .padding(.horizontal, 7)
            .padding(.vertical, 2)
            .background(Color(uiColor: .systemBackground).opacity(0.6), in: Capsule())
            .padding(4)
    }
}

/// The shape of the route on a plain background, for while its map isn't there (RouteSketch on Android).
private struct RouteSketch: View {
    let meet: Meet

    var body: some View {
        Canvas { context, size in
            let points = meet.route.points.map(MapInk.coordinate)
            guard let box = MapInk.bounds(points) else { return }
            // A degree of longitude is shorter than one of latitude, except at the equator.
            let narrow = cos((box.sw.latitude + box.ne.latitude) / 2 * .pi / 180)
            let w: Double = (box.ne.longitude - box.sw.longitude) * narrow
            let h: Double = box.ne.latitude - box.sw.latitude
            let width = Double(size.width), height = Double(size.height), pad = 24.0
            let scale: Double = min((width - 2 * pad) / max(w, 1e-6), (height - 2 * pad) / max(h, 1e-6))
            let left: Double = (width - w * scale) / 2
            let top: Double = (height - h * scale) / 2
            var path = Path()
            path.addLines(points.map { point -> CGPoint in
                let x: Double = left + (point.longitude - box.sw.longitude) * narrow * scale
                let y: Double = top + (box.ne.latitude - point.latitude) * scale
                return CGPoint(x: x, y: y)
            })
            context.stroke(path, with: .color(Brand.together), style: StrokeStyle(lineWidth: 4, lineCap: .round, lineJoin: .round))
        }
        .background(Color(uiColor: .secondarySystemFill))
    }
}

/// The still pictures of routes, each drawn once and kept, so scrolling back up the list doesn't draw them again.
@MainActor
private final class RoutePictures {
    static let shared = RoutePictures()
    private let kept = NSCache<NSString, UIImage>()
    private var underWay: [String: Task<UIImage?, Never>] = [:]
    /// False once a picture came back empty (some simulators can't draw them): live maps from then on.
    private var work = true

    private init() { kept.countLimit = 24 }

    static func key(_ meet: Meet, size: CGSize, dark: Bool) -> String {
        "\(meet.id)|\(meet.route.lengthMeters)|\(meet.stops.count)|\(dark)|\(size.width)|\(size.height)"
    }

    func ready(_ key: String) -> UIImage? { kept.object(forKey: key as NSString) }

    /// The picture, or nil when it can't be made. A row that scrolls away doesn't stop it: it's there when the row comes back.
    func picture(_ key: String, of meet: Meet, size: CGSize, dark: Bool) async -> UIImage? {
        if let image = ready(key) { return image }
        guard work else { return nil }
        if let task = underWay[key] { return await task.value }
        let task = Task { await savedOrDrawn(key, of: meet, size: size, dark: dark) }
        underWay[key] = task
        let image = await task.value
        underWay[key] = nil
        if let image { kept.setObject(image, forKey: key as NSString) }
        return image
    }

    private func savedOrDrawn(_ key: String, of meet: Meet, size: CGSize, dark: Bool) async -> UIImage? {
        if let image = await RoutePictureFiles.shared.saved(meetId: meet.id, key: key, scale: UIScreen.main.scale) { return image }
        guard let image = await RouteSnapshot(meet, size: size, dark: dark).draw() else { return nil }
        if Self.looksEmpty(image) {
            work = false
            return nil
        }
        await RoutePictureFiles.shared.keep(image, meetId: meet.id, key: key)
        return image
    }

    /// True when a picture is one flat colour or see-through all over its middle.
    private static func looksEmpty(_ image: UIImage) -> Bool {
        guard let cg = image.cgImage else { return true }
        let side = 24
        var pixels = [UInt8](repeating: 0, count: side * side * 4)
        guard let context = CGContext(
            data: &pixels, width: side, height: side, bitsPerComponent: 8, bytesPerRow: side * 4,
            space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        ) else { return false }
        context.draw(cg, in: CGRect(x: 0, y: 0, width: side, height: side))
        var low = 255, high = 0
        for y in 4..<(side - 6) {
            for x in 2..<(side - 2) {
                let at = (y * side + x) * 4
                let light = Int(pixels[at]) + Int(pixels[at + 1]) + Int(pixels[at + 2])
                low = min(low, light / 3)
                high = max(high, light / 3)
            }
        }
        return high - low < 6
    }
}

/// Draws one still picture of a meet's route on Karte's map.
@MainActor
private final class RouteSnapshot: NSObject, MLNMapSnapshotterDelegate {
    private let points: [CLLocationCoordinate2D]
    private let bends: [[LatLng]]
    private let markers: [RouteMarker]
    private let snapshotter: MLNMapSnapshotter
    private var finish: ((UIImage?) -> Void)?

    init(_ meet: Meet, size: CGSize, dark: Bool) {
        points = meet.route.points.map(MapInk.coordinate)
        bends = meet.route.bendLines
        markers = meet.routeMarkers
        let options = MLNMapSnapshotOptions(styleURL: MapInk.styleURL(dark: dark), camera: MLNMapCamera(), size: size)
        options.showsLogo = false
        options.showsAttribution = false // MapCredit shows it instead
        if let box = MapInk.bounds(points) {
            // Room round the route: for a pin at the top, half of one at the sides, and MapCredit below.
            let lat = (box.ne.latitude - box.sw.latitude) / max(size.height - 63, 20)
            let lng = (box.ne.longitude - box.sw.longitude) / max(size.width - 52, 20)
            options.coordinateBounds = MLNCoordinateBounds(
                sw: CLLocationCoordinate2D(latitude: box.sw.latitude - 21 * lat, longitude: box.sw.longitude - 26 * lng),
                ne: CLLocationCoordinate2D(latitude: box.ne.latitude + 42 * lat, longitude: box.ne.longitude + 26 * lng)
            )
        }
        snapshotter = MLNMapSnapshotter(options: options)
        super.init()
        snapshotter.delegate = self
    }

    func draw() async -> UIImage? {
        await withCheckedContinuation { done in
            finish = { [weak self] image in
                self?.finish = nil // whichever comes first
                done.resume(returning: image)
            }
            snapshotter.start { [self] snapshot, _ in finish?(snapshot?.image) }
            // With a poor signal the map's pieces may never all arrive.
            DispatchQueue.main.asyncAfter(deadline: .now() + 15) { [weak self] in
                guard let self, let finish = self.finish else { return }
                self.snapshotter.cancel()
                finish(nil)
            }
        }
    }

    nonisolated func mapSnapshotter(_ snapshotter: MLNMapSnapshotter, didFinishLoading style: MLNStyle) {
        MainActor.assumeIsolated { MapInk.addPreview(style, points: points, bends: bends, markers: markers) }
    }
}

private struct PreviewMap: UIViewRepresentable {
    let points: [CLLocationCoordinate2D]
    let bends: [[LatLng]]
    let markers: [RouteMarker]
    let dark: Bool

    func makeUIView(context: Context) -> PreviewMapView {
        PreviewMapView(points: points, bends: bends, markers: markers, dark: dark)
    }

    func updateUIView(_ view: PreviewMapView, context: Context) {
        view.setDark(dark)
    }
}

/// The preview map itself: the route on its casing and the markers, fitted to the map's size.
/// (A plain view holding the map, which it fits again whenever its size changes.)
final class PreviewMapView: UIView, MLNMapViewDelegate {
    private let map: MLNMapView
    private let points: [CLLocationCoordinate2D]
    private let bends: [[LatLng]]
    private let markers: [RouteMarker]
    private var dark: Bool
    private var fittedSize = CGSize.zero

    init(points: [CLLocationCoordinate2D], bends: [[LatLng]] = [], markers: [RouteMarker], dark: Bool) {
        self.points = points
        self.bends = bends
        self.markers = markers
        self.dark = dark
        map = MLNMapView(frame: .zero, styleURL: MapInk.styleURL(dark: dark))
        super.init(frame: .zero)
        map.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        map.frame = bounds
        map.delegate = self
        map.isUserInteractionEnabled = false
        map.logoView.isHidden = true
        map.compassView.compassVisibility = .hidden
        // The map credit stays (OpenStreetMap asks for it), tucked in the corner, off the route.
        map.attributionButtonPosition = .bottomRight
        map.attributionButtonMargins = CGPoint(x: 6, y: 6)
        map.tintColor = MapInk.ui("#8A9096")
        addSubview(map)
        isUserInteractionEnabled = false
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) is not used")
    }

    func setDark(_ value: Bool) {
        guard value != dark else { return }
        dark = value
        map.styleURL = MapInk.styleURL(dark: value)
    }

    // Fit the route once the map knows its size (a list lays it out after it is made).
    override func layoutSubviews() {
        super.layoutSubviews()
        map.frame = bounds
        if bounds.width > 0, bounds.height > 0, bounds.size != fittedSize {
            fittedSize = bounds.size
            // After the map has laid itself out at the new size, or it fits to its old (empty) size.
            DispatchQueue.main.async { [weak self] in self?.fit() }
        }
    }

    private func fit() {
        guard let box = MapInk.bounds(points), map.bounds.width > 0, map.bounds.height > 0 else { return }
        map.setVisibleCoordinateBounds(box, edgePadding: UIEdgeInsets(top: 48, left: 28, bottom: 14, right: 28), animated: false, completionHandler: nil)
    }

    func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
        MapInk.addPreview(style, points: points, bends: bends, markers: markers)
        fit()
    }
}
