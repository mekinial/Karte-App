import CoreLocation
import MapLibre
import Shared
import SwiftUI
import UIKit

/// The convoy on a tilted 3D road map, the same as Android's (RoadMap3D.kt): Karte's own day and
/// night styles, the road every car has driven (faded), the stretch the convoy covers (green when
/// together, amber when spread out), the road ahead (bright, with arrows), a pin for the meeting
/// point, each stop and the finish, and each car in its own shape and colour (or a badge with the
/// driver's initial), turned the way it drives and gliding between updates.
///
/// The camera follows the middle of the convoy, turned to face the way it is driving; after you
/// pan or pinch it leaves you alone for 15 seconds. [padding] is how much of the map the panels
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
    private static let sources = ["regroup-driven", "regroup-bends", "regroup-ahead", "regroup-convoy", "regroup-markers", "regroup-cars", "regroup-directions"]

    private weak var map: MLNMapView?
    private var style: MLNStyle?
    private var dark = false
    private var padding = UIEdgeInsets.zero
    private var state: ConvoyState?
    private var guidance = TurnByTurn.Guidance()
    /// Car pictures already given to the style, by name.
    private var images = Set<String>()
    private var markersShown: [RouteMarker]?
    private var directionsShown: [CLLocationCoordinate2D] = []
    private var userMovedAt = Date.distantPast
    private var firstCamera = true
    private var cameraFor: ConvoyState?
    private var cameraGuide = ""

    // Gliding: where each car is drawn now, and the animation moving it to its latest place.
    private var drawnAt: [String: Double] = [:]
    private var glideFrom: [String: Double] = [:]
    private var glidingTo: ConvoyState?
    private var glideStart: CFTimeInterval = 0
    private var link: CADisplayLink?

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
        glidingTo = nil
        map.styleURL = MapInk.styleURL(dark: value)
    }

    func setPadding(_ value: UIEdgeInsets) {
        guard value != padding, let map else { return }
        padding = value
        map.setContentInset(value, animated: false, completionHandler: nil)
    }

    // MARK: Map events

    func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
        self.style = style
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
        var source: [String: MLNShapeSource] = [:]
        for id in Self.sources {
            let s = MLNShapeSource(identifier: id, shape: nil, options: nil)
            style.addSource(s)
            source[id] = s
        }
        style.setImage(MapInk.arrowImage(), forName: "route-arrow")
        style.setImage(MapInk.puckImage(), forName: "me-puck")

        // Road already driven by every car: faded, so the eye goes to what's ahead.
        let driven = MLNLineStyleLayer(identifier: "regroup-driven", source: source["regroup-driven"]!)
        driven.lineColor = NSExpression(forConstantValue: MapInk.ui(dark ? "#5F6368" : "#A7ADB2"))
        driven.lineWidth = NSExpression(forConstantValue: 5)
        driven.lineOpacity = NSExpression(forConstantValue: 0.8)
        MapInk.round(driven)
        style.addLayer(driven)

        // Kerbs on the corners still ahead, under the route, so a twisty stretch shows from afar.
        MapInk.addKerbLayers(style, id: "regroup-bends", source: source["regroup-bends"]!, routeWidth: 6)
        MapInk.addRouteLayers(style, id: "regroup-ahead", source: source["regroup-ahead"]!, color: MapInk.route, casing: MapInk.routeCasing, width: 6)
        let arrows = MLNSymbolStyleLayer(identifier: "regroup-ahead-arrows", source: source["regroup-ahead"]!)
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
        MapInk.addRouteLayers(style, id: "regroup-convoy", source: source["regroup-convoy"]!, color: MapInk.route, casing: MapInk.routeCasing, width: 9)

        // Your turn-by-turn directions, in blue (your colour), over the convoy route.
        let directions = MLNLineStyleLayer(identifier: "regroup-directions", source: source["regroup-directions"]!)
        directions.lineColor = NSExpression(forConstantValue: MapInk.ui(MapInk.me))
        directions.lineWidth = NSExpression(forConstantValue: 5)
        directions.lineOpacity = NSExpression(forConstantValue: 0.9)
        MapInk.round(directions)
        style.addLayer(directions)

        style.addLayer(MapInk.markerLayer(id: "regroup-markers", source: source["regroup-markers"]!))

        // Each car is drawn one of three ways ("kind"): its own car shape (most cars), a badge with an
        // initial and a pointer (a car whose look isn't known), or the navigation arrow (you, watching
        // with directions but not in the convoy).
        let cars = source["regroup-cars"]!
        let pointers = MLNSymbolStyleLayer(identifier: "regroup-car-pointers", source: cars)
        pointers.predicate = NSPredicate(format: "kind == 'badge'")
        pointers.iconImageName = NSExpression(forKeyPath: "pointer")
        pointers.iconRotation = NSExpression(forKeyPath: "heading")
        pointers.iconRotationAlignment = NSExpression(forConstantValue: "map")
        pointers.iconPitchAlignment = NSExpression(forConstantValue: "map")
        pointers.iconAllowsOverlap = NSExpression(forConstantValue: true)
        pointers.iconIgnoresPlacement = NSExpression(forConstantValue: true)
        pointers.iconOpacity = NSExpression(forConstantValue: 0.9)
        pointers.iconScale = MapInk.carScale()
        style.addLayer(pointers)

        // Cars in their own shape and colour, turned the way they drive. They face the screen rather
        // than lying flat, so on the tilted 3D map they stay full size instead of squashing to a sliver.
        let shapes = MLNSymbolStyleLayer(identifier: "regroup-car-shapes", source: cars)
        shapes.predicate = NSPredicate(format: "kind == 'shape'")
        shapes.iconImageName = NSExpression(forKeyPath: "shape")
        shapes.iconScale = MapInk.carScale()
        shapes.iconRotation = NSExpression(forKeyPath: "heading")
        shapes.iconRotationAlignment = NSExpression(forConstantValue: "map")
        shapes.iconPitchAlignment = NSExpression(forConstantValue: "viewport")
        shapes.iconAllowsOverlap = NSExpression(forConstantValue: true)
        shapes.iconIgnoresPlacement = NSExpression(forConstantValue: true)
        shapes.symbolSortKey = NSExpression(forKeyPath: "rank")
        style.addLayer(shapes)

        // You, watching with directions: a navigation arrow lying on the road, turned the way you drive.
        let puck = MLNSymbolStyleLayer(identifier: "regroup-me-puck", source: cars)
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
        let badges = MLNSymbolStyleLayer(identifier: "regroup-car-badges", source: cars)
        badges.predicate = NSPredicate(format: "kind == 'badge'")
        badges.iconImageName = NSExpression(forKeyPath: "badge")
        badges.iconScale = MapInk.carScale()
        badges.iconAllowsOverlap = NSExpression(forConstantValue: true)
        badges.iconPitchAlignment = NSExpression(forConstantValue: "viewport")
        badges.symbolSortKey = NSExpression(forKeyPath: "rank")
        style.addLayer(badges)

        // The names (lead, last, you…): under the car, or above or beside it when that's taken, and
        // left out when there's no room, yours last.
        let names = MLNSymbolStyleLayer(identifier: "regroup-car-names", source: cars)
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
        guard let style, map != nil else { return }

        source("regroup-driven")?.shape = MapInk.line(state.drivenLine.map(MapInk.coordinate))
        source("regroup-ahead")?.shape = MapInk.line(state.aheadLine.map(MapInk.coordinate))
        source("regroup-convoy")?.shape = MapInk.line(state.convoyLine.map(MapInk.coordinate))
        source("regroup-bends")?.shape = MapInk.lines(state.bendLines)
        let together = state.isTogether
        (style.layer(withIdentifier: "regroup-convoy") as? MLNLineStyleLayer)?.lineColor =
            NSExpression(forConstantValue: MapInk.ui(together ? MapInk.route : MapInk.spread))
        (style.layer(withIdentifier: "regroup-convoy-casing") as? MLNLineStyleLayer)?.lineColor =
            NSExpression(forConstantValue: MapInk.ui(together ? MapInk.routeCasing : MapInk.spreadCasing))

        let markers = state.mapMarkers
        if markersShown != markers {
            markersShown = markers
            source("regroup-markers")?.shape = MapInk.markers(markers, style: style)
        }
        if !same(directionsShown, guidance.line) {
            directionsShown = guidance.line
            source("regroup-directions")?.shape = MapInk.line(guidance.line)
        }
        glideCars(state)
        moveCamera(state)
    }

    private func same(_ a: [CLLocationCoordinate2D], _ b: [CLLocationCoordinate2D]) -> Bool {
        a.count == b.count && a.first?.latitude == b.first?.latitude && a.last?.latitude == b.last?.latitude
            && a.first?.longitude == b.first?.longitude && a.last?.longitude == b.last?.longitude
    }

    /// Slides each car from where it is drawn to its new place over about a second, along the road,
    /// instead of jumping. A car that moved a long way (a fresh GPS fix after a tunnel) jumps.
    private func glideCars(_ state: ConvoyState) {
        // The screen redraws often with the same state; only a new state starts a new glide.
        guard glidingTo !== state else { return }
        glidingTo = state
        link?.invalidate()
        link = nil
        var from: [String: Double] = [:]
        for car in state.cars {
            let was = drawnAt[car.id]
            from[car.id] = (was == nil || abs(was! - car.metersAlongRoute) > 1_500) ? car.metersAlongRoute : was!
        }
        glideFrom = from
        let ids = Set(state.cars.map(\.id))
        drawnAt = drawnAt.filter { ids.contains($0.key) }
        if state.cars.allSatisfy({ abs(from[$0.id]! - $0.metersAlongRoute) < 0.5 }) {
            drawCars(1)
            return
        }
        drawCars(0)
        glideStart = CACurrentMediaTime()
        let link = CADisplayLink(target: self, selector: #selector(tick))
        link.add(to: .main, forMode: .common)
        self.link = link
    }

    @objc private func tick() {
        let t = min(1, (CACurrentMediaTime() - glideStart) / 0.95)
        drawCars(t)
        if t >= 1 {
            link?.invalidate()
            link = nil
        }
    }

    private func drawCars(_ t: Double) {
        guard let state = glidingTo, let style else { return }
        let hidden = state.mapHiddenIds // cars stacked under the one ahead, as at the meeting point
        let labels = state.mapLabels
        var features: [MLNShape & MLNFeature] = []
        for car in state.cars {
            let start = glideFrom[car.id] ?? car.metersAlongRoute
            let meters = start + (car.metersAlongRoute - start) * t
            drawnAt[car.id] = meters
            if hidden.contains(car.id) { continue }
            features.append(carFeature(state, car, meters: meters, label: labels[car.id] ?? "", style: style))
        }
        // With directions on, show where you are even when you're only watching the convoy.
        if guidance.active, state.myCarId == nil, let me = guidance.me {
            let dot = MLNPointFeature()
            dot.coordinate = me
            dot.attributes = ["kind": "puck", "heading": guidance.heading ?? 0, "name": "You", "rank": 0]
            features.append(dot)
        }
        source("regroup-cars")?.shape = MLNShapeCollectionFeature(shapes: features)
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
        feature.coordinate = MapInk.coordinate(state.route.pointAt(distance: meters))
        var attributes: [String: Any] = [
            "heading": state.route.headingAt(distance: meters),
            "name": label,
            // Which label keeps its place when they crowd: yours first, then lead / last, then the rest.
            "rank": mine ? 0 : (label.isEmpty ? 2 : 1),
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

    private func moveCamera(_ state: ConvoyState) {
        guard let map, map.bounds.width > 0, map.bounds.height > 0 else { return }
        // Move only for a new convoy state or a new fix of yours, not every time the screen redraws.
        let guideKey = guidance.active ? "\(guidance.me?.latitude ?? 0),\(guidance.me?.longitude ?? 0),\(guidance.heading ?? -1)" : ""
        guard cameraFor !== state || cameraGuide != guideKey else { return }
        cameraFor = state
        cameraGuide = guideKey
        // Leave the map alone for a while after you pan, pinch or turn it.
        if Date().timeIntervalSince(userMovedAt) < 15 { return }

        let center: CLLocationCoordinate2D
        let zoom: Double, pitch: Double, heading: Double
        if guidance.active, let me = guidance.me {
            // While you have directions, follow your own car, facing the way you drive.
            center = me
            zoom = 17
            pitch = 60
            heading = guidance.heading ?? map.direction
        } else {
            guard !state.cars.isEmpty else { return }
            // Halfway between the front and back car, zoomed out to fit both, so a car cut off stays in view.
            let middle = state.viewCenterMeters
            let span = state.viewSpanMeters
            let at = state.route.pointAt(distance: middle)
            let ahead = state.route.pointAt(distance: middle + 120)
            let gathering = state.isGathering
            center = MapInk.coordinate(at)
            zoom = gathering ? 16.5 : max(11, 15.5 - log2(max(1, span / 450)))
            pitch = gathering ? 45 : (span > 900 ? 40 : 60)
            heading = gathering ? map.direction : Self.bearing(from: at, to: ahead)
        }
        let altitude = MLNAltitudeForZoomLevel(zoom, CGFloat(pitch), center.latitude, map.bounds.size)
        let camera = MLNMapCamera(lookingAtCenter: center, altitude: altitude, pitch: CGFloat(pitch), heading: heading)
        if firstCamera {
            firstCamera = false
            map.setCamera(camera, animated: false)
        } else {
            map.setCamera(camera, withDuration: 0.9, animationTimingFunction: CAMediaTimingFunction(name: .easeInEaseOut))
        }
    }

    private static func bearing(from a: LatLng, to b: LatLng) -> Double {
        let lat1 = a.lat * .pi / 180, lat2 = b.lat * .pi / 180
        let dLng = (b.lng - a.lng) * .pi / 180
        let y = sin(dLng) * cos(lat2)
        let x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLng)
        return (atan2(y, x) * 180 / .pi + 360).truncatingRemainder(dividingBy: 360)
    }
}
