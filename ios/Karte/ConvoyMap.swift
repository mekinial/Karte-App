import CoreLocation
import MapLibre
import Shared
import SwiftUI
import UIKit

/// The convoy on a tilted 3D road map, the same as Android's (RoadMap3D.kt): Karte's own day and
/// night styles, the road every car has driven (faded), the stretch the convoy covers (green when
/// together, amber when spread out), the road ahead (bright, with arrows), a pin for the meeting
/// point, each stop and the finish, and each car in its own shape and colour (or a badge with the
/// driver's initial), turned the way it drives and moving smoothly between updates (MapMotion,
/// in the shared code, redrawn on every screen refresh).
///
/// The camera follows the middle of the convoy, turned to face the way it is driving, gliding with
/// the cars; after you pan or pinch it leaves you alone for 15 seconds. [padding] is how much of the map the panels
/// cover, so the convoy and the map credits stay in the part you can see.
struct ConvoyMap: UIViewRepresentable {
    let state: ConvoyState
    let guidance: TurnByTurn.Guidance
    let padding: UIEdgeInsets

    func makeCoordinator() -> ConvoyMapCoordinator {
        ConvoyMapCoordinator()
    }

    func makeUIView(context: Context) -> MLNMapView {
        let dark = context.environment.colorScheme == .dark
        let map = MLNMapView(frame: .zero, styleURL: MapInk.styleURL(dark: dark))
        context.coordinator.attach(map, dark: dark)
        return map
    }

    func updateUIView(_ map: MLNMapView, context: Context) {
        let coordinator = context.coordinator
        coordinator.setDark(context.environment.colorScheme == .dark)
        coordinator.setPadding(padding)
        coordinator.show(state, guidance: guidance)
    }

    static func dismantleUIView(_ map: MLNMapView, coordinator: ConvoyMapCoordinator) {
        coordinator.stop()
    }
}

final class ConvoyMapCoordinator: NSObject, MLNMapViewDelegate {
    private static let sources = ["karte-driven", "karte-bends", "karte-ahead", "karte-convoy", "karte-markers", "karte-cars", "karte-directions"]

    private weak var map: MLNMapView?
    /// The speed limit in the map's corner, kept clear of what covers the map.
    private let sign = SpeedSignView()
    private var style: MLNStyle?
    private var dark = false
    private var padding = UIEdgeInsets.zero
    private var state: ConvoyState?
    private var guidance = TurnByTurn.Guidance()
    /// Car pictures already given to the style, by name.
    private var images = Set<String>()
    private var markersShown: [RouteMarker]?
    private var labelsHidden: Bool?
    private var directionsShown: [CLLocationCoordinate2D] = []
    private var userMovedAt = Date.distantPast
    /// The car screen's choice: true follows your own car with the road ahead, false the whole convoy.
    /// Nil, on the phone: the whole convoy, and your car while directions are on.
    var followMe: Bool? {
        didSet { motion.followMe = followMe == true }
    }

    // Smooth motion: the cars and camera are redrawn on every screen refresh (see tick).
    private let motion = MapMotion()
    private var link: CADisplayLink?
    private var bendsShown: [[LatLng]]?
    private var togetherShown: Bool?
    private var drawnCamera: MapMotion.Camera?

    func attach(_ map: MLNMapView, dark: Bool) {
        self.map = map
        self.dark = dark
        map.delegate = self
        map.automaticallyAdjustsContentInset = false
        map.compassView.compassVisibility = .hidden // the camera turns with the convoy by itself
        map.tintColor = MapInk.ui("#8A9096") // the map credit, in a quiet grey
        map.allowsRotating = true
        map.allowsTilting = true
        map.accessibilityLabel = "Convoy map"
        map.addSubview(sign)
        let link = CADisplayLink(target: self, selector: #selector(tick))
        link.preferredFrameRateRange = CAFrameRateRange(minimum: 30, maximum: 60, preferred: 60)
        link.add(to: .main, forMode: .common)
        self.link = link
    }

    func stop() {
        link?.invalidate()
        link = nil
    }

    func setDark(_ value: Bool) {
        guard value != dark, let map else { return }
        dark = value
        style = nil
        images.removeAll()
        markersShown = nil
        directionsShown = []
        map.styleURL = MapInk.styleURL(dark: value)
    }

    func setPadding(_ value: UIEdgeInsets) {
        guard value != padding, let map else { return }
        padding = value
        drawnCamera = nil // the same view, but in a different part of the screen
        map.setContentInset(value, animated: false, completionHandler: nil)
    }

    // MARK: Map events

    func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
        self.style = style
        labelsHidden = nil
        togetherShown = nil
        bendsShown = nil
        markersShown = nil
        directionsShown = []
        motion.redrawAll()
        // No fade-in when labels are placed: the cars and their names are redrawn every frame while the
        // camera follows them, and a name fading in from nothing each time can stay invisible (seen on
        // the CarPlay screen once the map zooms with speed). As on Android (RoadMap3D.kt).
        style.performsPlacementTransitions = false
        addLayers(style)
        if let state { show(state, guidance: guidance) }
    }

    func mapView(_ mapView: MLNMapView, regionWillChangeWith reason: MLNCameraChangeReason, animated: Bool) {
        let gestures: MLNCameraChangeReason = [.gesturePan, .gesturePinch, .gestureRotate, .gestureZoomIn, .gestureZoomOut, .gestureOneFingerZoom, .gestureTilt]
        if !reason.isDisjoint(with: gestures) { userMovedAt = Date() }
    }

    // MARK: Layers

    private func addLayers(_ style: MLNStyle) {
        MapInk.addBuildings3D(style, dark: dark)
        MapInk.addLandmarks(style, dark: dark)
        var source: [String: MLNShapeSource] = [:]
        for id in Self.sources {
            let s = MLNShapeSource(identifier: id, shape: nil, options: nil)
            style.addSource(s)
            source[id] = s
        }
        style.setImage(MapInk.arrowImage(), forName: "route-arrow")
        style.setImage(MapInk.puckImage(), forName: "me-puck")

        // Road already driven by every car: faded, so the eye goes to what's ahead.
        let driven = MLNLineStyleLayer(identifier: "karte-driven", source: source["karte-driven"]!)
        driven.lineColor = NSExpression(forConstantValue: MapInk.ui(dark ? "#5F6368" : "#A7ADB2"))
        driven.lineWidth = NSExpression(forConstantValue: 5)
        driven.lineOpacity = NSExpression(forConstantValue: 0.8)
        MapInk.round(driven)
        style.addLayer(driven)

        // Kerbs on the corners still ahead, under the route, so a twisty stretch shows from afar.
        MapInk.addKerbLayers(style, id: "karte-bends", source: source["karte-bends"]!, routeWidth: 6)
        let glow = DrivingMap.shared.glowOpacity(dark: dark)
        MapInk.addRouteLayers(style, id: "karte-ahead", source: source["karte-ahead"]!, color: MapInk.route, casing: MapInk.routeCasing, width: 6, glow: glow)
        let arrows = MLNSymbolStyleLayer(identifier: "karte-ahead-arrows", source: source["karte-ahead"]!)
        arrows.symbolPlacement = NSExpression(forConstantValue: "line")
        arrows.symbolSpacing = NSExpression(forConstantValue: 90)
        arrows.iconImageName = NSExpression(forConstantValue: "route-arrow")
        arrows.iconAllowsOverlap = NSExpression(forConstantValue: true)
        arrows.iconIgnoresPlacement = NSExpression(forConstantValue: true)
        arrows.iconRotationAlignment = NSExpression(forConstantValue: "map")
        arrows.iconPitchAlignment = NSExpression(forConstantValue: "map")
        style.addLayer(arrows)

        // The stretch of road the convoy covers, from the last car to the front: a wider line whose
        // colour says at a glance whether the group is together (green) or spread out (amber).
        MapInk.addRouteLayers(style, id: "karte-convoy", source: source["karte-convoy"]!, color: MapInk.route, casing: MapInk.routeCasing, width: 9, glow: glow)

        // Your turn-by-turn directions, in blue (your colour), over the convoy route.
        let directions = MLNLineStyleLayer(identifier: "karte-directions", source: source["karte-directions"]!)
        directions.lineColor = NSExpression(forConstantValue: MapInk.ui(MapInk.me))
        directions.lineWidth = NSExpression(forConstantValue: 5)
        directions.lineOpacity = NSExpression(forConstantValue: 0.9)
        MapInk.round(directions)
        style.addLayer(directions)

        style.addLayer(MapInk.markerLayer(id: "karte-markers", source: source["karte-markers"]!))

        // Each car is drawn one of three ways ("kind"): its own car shape (most cars), a badge with an
        // initial and a pointer (a car whose look isn't known), or the navigation arrow (you, watching
        // with directions but not in the convoy).
        let cars = source["karte-cars"]!
        // A car without signal is drawn faded where it was last seen; its label stays readable.
        let fade = NSExpression(format: "mgl_coalesce({fade, 1})")
        let pointers = MLNSymbolStyleLayer(identifier: "karte-car-pointers", source: cars)
        pointers.predicate = NSPredicate(format: "kind == 'badge'")
        pointers.iconImageName = NSExpression(forKeyPath: "pointer")
        pointers.iconRotation = NSExpression(forKeyPath: "heading")
        pointers.iconRotationAlignment = NSExpression(forConstantValue: "map")
        pointers.iconPitchAlignment = NSExpression(forConstantValue: "map")
        pointers.iconAllowsOverlap = NSExpression(forConstantValue: true)
        pointers.iconIgnoresPlacement = NSExpression(forConstantValue: true)
        pointers.iconOpacity = NSExpression(format: "0.9 * mgl_coalesce({fade, 1})")
        pointers.iconScale = MapInk.carScale()
        style.addLayer(pointers)

        // Cars in their own shape and colour, turned the way they drive. They face the screen rather
        // than lying flat, so on the tilted 3D map they stay full size instead of squashing to a sliver.
        let shapes = MLNSymbolStyleLayer(identifier: "karte-car-shapes", source: cars)
        shapes.predicate = NSPredicate(format: "kind == 'shape'")
        shapes.iconImageName = NSExpression(forKeyPath: "shape")
        shapes.iconOpacity = fade
        shapes.iconScale = MapInk.carScale()
        shapes.iconRotation = NSExpression(forKeyPath: "heading")
        shapes.iconRotationAlignment = NSExpression(forConstantValue: "map")
        shapes.iconPitchAlignment = NSExpression(forConstantValue: "viewport")
        shapes.iconAllowsOverlap = NSExpression(forConstantValue: true)
        shapes.iconIgnoresPlacement = NSExpression(forConstantValue: true)
        shapes.symbolSortKey = NSExpression(forKeyPath: "top")
        style.addLayer(shapes)

        // You, watching with directions: a navigation arrow lying on the road, turned the way you drive.
        let puck = MLNSymbolStyleLayer(identifier: "karte-me-puck", source: cars)
        puck.predicate = NSPredicate(format: "kind == 'puck'")
        puck.iconImageName = NSExpression(forConstantValue: "me-puck")
        puck.iconRotation = NSExpression(forKeyPath: "heading")
        puck.iconRotationAlignment = NSExpression(forConstantValue: "map")
        puck.iconPitchAlignment = NSExpression(forConstantValue: "map")
        puck.iconAllowsOverlap = NSExpression(forConstantValue: true)
        puck.iconIgnoresPlacement = NSExpression(forConstantValue: true)
        style.addLayer(puck)

        // Badges are always drawn (every car must show), and take up room, so the names give way
        // instead of printing over another car.
        let badges = MLNSymbolStyleLayer(identifier: "karte-car-badges", source: cars)
        badges.predicate = NSPredicate(format: "kind == 'badge'")
        badges.iconImageName = NSExpression(forKeyPath: "badge")
        badges.iconOpacity = fade
        badges.iconScale = MapInk.carScale()
        badges.iconAllowsOverlap = NSExpression(forConstantValue: true)
        badges.iconPitchAlignment = NSExpression(forConstantValue: "viewport")
        badges.symbolSortKey = NSExpression(forKeyPath: "top")
        style.addLayer(badges)

        // The names (lead, last, you…): under the car, or above or beside it when that's taken, and
        // left out when there's no room, yours last.
        let names = MLNSymbolStyleLayer(identifier: "karte-car-names", source: cars)
        names.predicate = NSPredicate(format: "name != ''")
        names.text = NSExpression(forKeyPath: "name")
        names.textFontNames = NSExpression(forConstantValue: ["Noto Sans Bold"]) // a font OpenFreeMap serves
        names.textFontSize = NSExpression(forConstantValue: 12)
        names.textVariableAnchor = NSExpression(forConstantValue: ["top", "bottom", "left", "right"])
        names.textRadialOffset = NSExpression(forConstantValue: 1.5)
        names.textColor = NSExpression(forConstantValue: MapInk.ui(dark ? "#F2F4F2" : "#111417"))
        names.textHaloColor = NSExpression(forConstantValue: MapInk.ui(dark ? "#111417" : "#FFFFFF"))
        names.textHaloWidth = NSExpression(forConstantValue: 1.6)
        names.symbolSortKey = NSExpression(forKeyPath: "rank")
        style.addLayer(names)
    }

    private func source(_ id: String) -> MLNShapeSource? {
        style?.source(withIdentifier: id) as? MLNShapeSource
    }

    // MARK: Drawing the convoy

    func show(_ state: ConvoyState, guidance: TurnByTurn.Guidance) {
        self.state = state
        self.guidance = guidance
        sign.show(state.speedSign)
        guard let style, map != nil else { return }

        // The driven, convoy and ahead lines end at the cars, so they are drawn with them (tick).
        motion.update(state: state, nowMs: Self.now())
        // Only what changed: every hand-over makes the map work, and a state comes in every second or so.
        let bends = state.bendLines
        if bendsShown != bends {
            bendsShown = bends
            source("karte-bends")?.shape = MapInk.lines(bends)
        }
        let together = state.isTogether
        if togetherShown != together {
            togetherShown = together
            let line = NSExpression(forConstantValue: MapInk.ui(together ? MapInk.route : MapInk.spread))
            (style.layer(withIdentifier: "karte-convoy") as? MLNLineStyleLayer)?.lineColor = line
            (style.layer(withIdentifier: "karte-convoy-glow") as? MLNLineStyleLayer)?.lineColor = line
            (style.layer(withIdentifier: "karte-convoy-casing") as? MLNLineStyleLayer)?.lineColor =
                NSExpression(forConstantValue: MapInk.ui(together ? MapInk.routeCasing : MapInk.spreadCasing))
        }
        // On the road, shop, building and water names go, so road names, the route and the cars stand out.
        let calm = DrivingMap.shared.hidesLabels(phase: state.phase)
        if labelsHidden != calm {
            labelsHidden = calm
            for id in DrivingMap.shared.quietLabelLayers {
                style.layer(withIdentifier: id)?.isVisible = !calm
            }
            // The buildings lie flat and fade, as on Waze; back in 3D at the meeting point and the finish.
            for id in DrivingMap.shared.buildings3dLayers {
                style.layer(withIdentifier: id)?.isVisible = !calm
            }
            style.layer(withIdentifier: DrivingMap.shared.LANDMARKS_LAYER)?.isVisible = calm
            (style.layer(withIdentifier: DrivingMap.shared.FLAT_BUILDINGS_LAYER) as? MLNFillStyleLayer)?.fillOpacity =
                NSExpression(forConstantValue: calm ? DrivingMap.shared.FLAT_BUILDINGS_OPACITY_DRIVING : 1.0)
        }

        let markers = state.mapMarkers
        if markersShown != markers {
            markersShown = markers
            source("karte-markers")?.shape = MapInk.markers(markers, style: style)
        }
        if !same(directionsShown, guidance.line) {
            directionsShown = guidance.line
            source("karte-directions")?.shape = MapInk.line(guidance.line)
        }
        motion.redrawCars() // on the next frame, with the new state's colours and labels, and where you are now
    }

    private func same(_ a: [CLLocationCoordinate2D], _ b: [CLLocationCoordinate2D]) -> Bool {
        a.count == b.count && a.first?.latitude == b.first?.latitude && a.last?.latitude == b.last?.latitude
            && a.first?.longitude == b.first?.longitude && a.last?.longitude == b.last?.longitude
    }

    private static func now() -> Int64 { Int64(CACurrentMediaTime() * 1000) }

    /// Every screen refresh: the cars where MapMotion says they are now, the lines that end at
    /// them, and the camera following them. Skipped when nothing on the map would change.
    @objc private func tick() {
        placeSign()
        guard let state, style != nil, let map, map.bounds.width > 0 else { return }
        let now = Self.now()
        let following = guidance.active && guidance.me != nil && followMe != false
        motion.viewHeight = Double(map.bounds.height - padding.top - padding.bottom)
        let frame = motion.frame(state: state, nowMs: now, withCamera: !following)
        // Every point handed over crosses from Kotlin to Swift to the map, so only the lines that moved.
        if frame.drawDriven { source("karte-driven")?.shape = MapInk.line(frame.drivenLine.map(MapInk.coordinate)) }
        if frame.drawAhead { source("karte-ahead")?.shape = MapInk.line(frame.aheadLine.map(MapInk.coordinate)) }
        if frame.drawConvoy { source("karte-convoy")?.shape = MapInk.line(frame.convoyLine.map(MapInk.coordinate)) }
        if frame.drawCars { drawCars(state, frame.meters) }
        moveCamera(frame, following: following, now: now)
    }

    /// In the bottom left of the part of the map that isn't covered, above the map's logo.
    private func placeSign() {
        guard let map, !sign.isHidden else { return }
        let above: CGFloat = map.logoView.isHidden ? 12 : 40
        let corner = CGPoint(x: padding.left + 12, y: map.bounds.height - padding.bottom - above - SpeedSignView.size.height)
        if sign.frame.origin != corner { sign.frame.origin = corner }
    }

    private func drawCars(_ state: ConvoyState, _ meters: [String: KotlinDouble]) {
        guard let style else { return }
        let hidden = state.mapHiddenIds // cars stacked under the one ahead, as at the meeting point
        let labels = state.mapLabels
        var features: [MLNShape & MLNFeature] = []
        for car in state.cars where !hidden.contains(car.id) {
            let at = meters[car.id]?.doubleValue ?? car.metersAlongRoute
            features.append(carFeature(state, car, meters: at, label: labels[car.id] ?? "", style: style))
        }
        // With directions on, show where you are even when you're only watching the convoy.
        if guidance.active, state.myCarId == nil, let me = guidance.me {
            let dot = MLNPointFeature()
            dot.coordinate = me
            dot.attributes = ["kind": "puck", "heading": guidance.heading ?? 0, "name": "You", "rank": 0]
            features.append(dot)
        }
        source("karte-cars")?.shape = MLNShapeCollectionFeature(shapes: features)
    }

    private func carFeature(_ state: ConvoyState, _ car: Car, meters: Double, label: String, style: MLNStyle) -> MLNPointFeature {
        let mine = car.id == state.myCarId
        let color: String
        if mine { color = MapInk.me }
        else if state.signalLostIds.contains(car.id) { color = MapInk.quiet }
        else if state.isGathering && !state.checkedInIds.contains(car.id) { color = MapInk.quiet }
        else if state.cutOffIds.contains(car.id) { color = MapInk.cutOff }
        else { color = MapInk.together }

        let feature = MLNPointFeature()
        // Off the route (a detour): where the car really is, not its nearest point on the route.
        feature.coordinate = MapInk.coordinate(car.offRoute ?? state.route.pointAt(distance: meters))
        var attributes: [String: Any] = [
            "heading": state.route.headingAt(distance: meters),
            "name": label,
            // Which label keeps its place when they crowd: yours first, then lead / last, then the rest.
            "rank": mine ? 0 : (label.isEmpty ? 2 : 1),
            // Which car is drawn over the others when they're close together: yours, then one cut off.
            "top": mine ? 2 : (color == MapInk.cutOff ? 1 : 0),
            "fade": state.isFaded(carId: car.id) ? DrivingMap.shared.LOST_CAR_OPACITY : 1.0,
        ]
        if let look = state.looks[car.id] {
            // Its own shape and colour, on a ring when it needs attention (you, cut off, no signal).
            let ring = color == MapInk.together ? nil : color
            let name = "car-\(look.encode())-\(ring ?? "")"
            if images.insert(name).inserted { style.setImage(MapInk.carImage(look, ring: ring), forName: name) }
            attributes["kind"] = "shape"
            attributes["shape"] = name
        } else {
            let badge = "badge-\(color)-\(car.initial)-\(mine)"
            if images.insert(badge).inserted {
                style.setImage(MapInk.badgeImage(MapInk.ui(color), initial: car.initial, big: mine), forName: badge)
            }
            let pointer = "pointer-\(color)"
            if images.insert(pointer).inserted { style.setImage(MapInk.pointerImage(MapInk.ui(color)), forName: pointer) }
            attributes["kind"] = "badge"
            attributes["badge"] = badge
            attributes["pointer"] = pointer
        }
        feature.attributes = attributes
        return feature
    }

    // MARK: Camera

    private func moveCamera(_ frame: MapMotion.Frame, following: Bool, now: Int64) {
        guard let map else { return }
        // Leave the map alone for a while after you pan, pinch or turn it; then glide back from there.
        if Date().timeIntervalSince(userMovedAt) < 15 {
            let here = MapMotion.Camera(
                center: LatLng(lat: map.centerCoordinate.latitude, lng: map.centerCoordinate.longitude),
                zoom: map.zoomLevel, pitch: Double(map.camera.pitch), heading: KotlinDouble(value: map.direction)
            )
            motion.resetCamera(camera: here, nowMs: now)
            drawnCamera = nil
            return
        }
        let camera: MapMotion.Camera?
        if following, let me = guidance.me {
            // While you have directions, follow your own car, facing the way you drive.
            let target = MapMotion.Camera(
                center: LatLng(lat: me.latitude, lng: me.longitude), zoom: 17, pitch: 60,
                heading: KotlinDouble(value: guidance.heading ?? map.direction)
            )
            camera = motion.follow(target: target, nowMs: now)
        } else {
            camera = frame.camera
        }
        guard let camera, MapMotion.companion.isVisibleMove(from: drawnCamera, to: camera) else { return }
        drawnCamera = camera
        let center = CLLocationCoordinate2D(latitude: camera.center.lat, longitude: camera.center.lng)
        let pitch = CGFloat(camera.pitch)
        let altitude = MLNAltitudeForZoomLevel(camera.zoom, pitch, center.latitude, map.bounds.size)
        let heading = camera.heading?.doubleValue ?? map.direction
        map.setCamera(MLNMapCamera(lookingAtCenter: center, altitude: altitude, pitch: pitch, heading: heading), animated: false)
    }
}
