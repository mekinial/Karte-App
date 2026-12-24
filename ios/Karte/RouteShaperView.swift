import CoreLocation
import MapLibre
import Shared
import SwiftUI
import UniformTypeIdentifiers

/// Where the organiser shapes the route (the same as Android's RouteShaper.kt): the fastest way by
/// default, bent through pass-through points tapped on the map (tap one again to remove it), or a
/// route loaded from a GPX file.
struct RouteShaperView: View {
    let start: Place?
    let stops: [Place]
    let finish: Place?
    @Binding var via: [LatLng]
    @Binding var loaded: GpxRoute?

    @State private var line: [LatLng]?
    @State private var fetching = false
    @State private var problem: String?
    @State private var picking = false
    /// What the map last fitted itself to (the whole route), when the places change.
    @State private var fitTo: [LatLng] = []
    @State private var fitted = ""

    private var draft: MeetDraft {
        MeetDraft(
            title: "",
            startsAtEpochMs: 0,
            meetingPoint: start,
            destination: finish,
            stops: stops,
            maxCars: 2,
            notes: "",
            via: via,
            loadedRoute: loaded
        )
    }

    /// Changes whenever the route has to be looked up again.
    private var routeKey: String {
        let places = ([start] + stops.map { Optional($0) } + [finish]).map { $0?.name ?? "-" }.joined(separator: "|")
        let points = via.map { "\($0.lat),\($0.lng)" }.joined(separator: ";")
        return "\(places)#\(points)#\(loaded?.name ?? "")#\(loaded?.points.count ?? 0)"
    }

    var body: some View {
        if let start, let finish {
            let shown = RouteShaping.shared.line(draft: draft, fetched: line)
            VStack(alignment: .leading, spacing: 10) {
                map(start: start, finish: finish, shown: shown)
                    .frame(height: 280)
                    .clipShape(Brand.control)
                Text(RouteShaping.shared.summary(draft: draft, fetched: line, fetching: fetching))
                    .font(.subheadline)
                ForEach([RouteShaping.shared.startWarning(draft: draft), problem].compactMap { $0 }, id: \.self) {
                    Text($0).font(.subheadline).foregroundStyle(Brand.redText)
                }
                // One row, or one under the other where the words don't fit (a small phone, large text).
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 8) { pointButtons; fileButton }
                    VStack(alignment: .leading, spacing: 8) {
                        HStack(spacing: 8) { pointButtons }
                        fileButton
                    }
                    VStack(alignment: .leading, spacing: 8) { pointButtons; fileButton }
                }
                .buttonStyle(LineButtonStyle())
                .font(.subheadline)
                .lineLimit(1)
            }
            .padding(.vertical, 6)
            .task(id: routeKey) { await lookUp() }
            .onChange(of: shown.count) { fit(shown) }
            .onAppear { fit(shown) }
            .fileImporter(isPresented: $picking, allowedContentTypes: [.data, .xml]) { result in
                load(result)
            }
        } else {
            Text(RouteShaping.shared.PICK_PLACES_FIRST)
                .font(.subheadline)
                .foregroundStyle(Brand.quietText)
        }
    }

    @ViewBuilder
    private var pointButtons: some View {
        if loaded == nil {
            Button("Undo point") { via = Array(via.dropLast()) }
                .disabled(via.isEmpty)
            if !via.isEmpty {
                Button("Fastest way") { via = []; problem = nil }
            }
        }
    }

    @ViewBuilder
    private var fileButton: some View {
        if loaded == nil {
            Button("Load GPX file") { picking = true }
        } else {
            Button("Remove loaded route") { loaded = nil }
        }
    }

    private func map(start: Place, finish: Place, shown: [LatLng]) -> some View {
        let markers = ConvoyKt.routeMarkersFor(meetingPoint: start, stops: stops, finish: finish)
        let points = loaded == nil ? via : []
        return ShaperMap(
            line: shown.map(MapInk.coordinate),
            markers: markers,
            via: points.map(MapInk.coordinate),
            fitKey: fitted,
            fitTo: fitTo.map(MapInk.coordinate),
            onTap: { spot in
                guard loaded == nil else { return }
                if RouteShaping.shared.room(draft: draft) <= 0 {
                    problem = RouteShaping.shared.tooMany(draft: draft)
                } else {
                    problem = nil
                    via = via + [LatLng(lat: spot.latitude, lng: spot.longitude)]
                }
            },
            onRemove: { index in
                problem = nil
                via = via.enumerated().filter { $0.offset != index }.map(\.element)
            }
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("route-shaper-map")
        .accessibilityLabel("Route map. Tap the map to bend the route through that spot, or tap a white point to remove it.")
    }

    /// Looks up the road (taps in quick succession make one request).
    private func lookUp() async {
        fetching = true
        try? await Task.sleep(nanoseconds: 250_000_000)
        if Task.isCancelled { return }
        let key = routeKey
        let road: [LatLng]? = await withCheckedContinuation { done in
            MeetStore.shared.previewRoute(draft: draft) { result in done.resume(returning: result) }
        }
        guard key == routeKey else { return }
        line = road
        fetching = false
    }

    /// Fits the whole route when the places change, not on every tap (that would jump about).
    private func fit(_ shown: [LatLng]) {
        let key = "\(start?.name ?? "")|\(finish?.name ?? "")|\(loaded?.name ?? "")|\(line == nil)"
        guard key != fitted, shown.count >= 2 else { return }
        fitted = key
        fitTo = shown + [start?.location, finish?.location].compactMap { $0 }
    }

    private func load(_ result: Result<URL, Error>) {
        guard case let .success(url) = result else { return }
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        let limit = Int(RouteShaping.shared.MAX_GPX_BYTES)
        guard let data = try? Data(contentsOf: url), data.count <= limit,
              let text = String(data: data, encoding: .utf8) else {
            problem = RouteShaping.shared.UNREADABLE_FILE
            return
        }
        guard let route = Gpx.shared.parse(text: text) else {
            problem = RouteShaping.shared.NO_ROUTE_IN_FILE
            return
        }
        problem = nil
        via = []
        loaded = route
    }
}

/// The route shaper's map: the road, the meeting point, stops and finish, and a white dot for each
/// pass-through point. It pans and zooms but doesn't turn or tilt, so taps land where you expect.
private struct ShaperMap: UIViewRepresentable {
    let line: [CLLocationCoordinate2D]
    let markers: [RouteMarker]
    let via: [CLLocationCoordinate2D]
    let fitKey: String
    let fitTo: [CLLocationCoordinate2D]
    let onTap: (CLLocationCoordinate2D) -> Void
    let onRemove: (Int) -> Void

    func makeCoordinator() -> ShaperMapCoordinator {
        ShaperMapCoordinator()
    }

    func makeUIView(context: Context) -> MLNMapView {
        let dark = context.environment.colorScheme == .dark
        let map = MLNMapView(frame: .zero, styleURL: MapInk.styleURL(dark: dark))
        context.coordinator.attach(map, dark: dark)
        return map
    }

    func updateUIView(_ map: MLNMapView, context: Context) {
        let coordinator = context.coordinator
        coordinator.onTap = onTap
        coordinator.onRemove = onRemove
        coordinator.setDark(context.environment.colorScheme == .dark)
        coordinator.show(line: line, markers: markers, via: via)
        coordinator.fit(key: fitKey, points: fitTo)
    }
}

final class ShaperMapCoordinator: NSObject, MLNMapViewDelegate {
    var onTap: (CLLocationCoordinate2D) -> Void = { _ in }
    var onRemove: (Int) -> Void = { _ in }
    private weak var map: MLNMapView?
    private var style: MLNStyle?
    private var dark = false
    private var line: [CLLocationCoordinate2D] = []
    private var markers: [RouteMarker] = []
    private var via: [CLLocationCoordinate2D] = []
    private var fittedKey = ""
    private var pendingFit: (key: String, points: [CLLocationCoordinate2D])?

    func attach(_ map: MLNMapView, dark: Bool) {
        self.map = map
        self.dark = dark
        map.delegate = self
        map.allowsRotating = false
        map.allowsTilting = false
        map.compassView.compassVisibility = .hidden
        map.logoView.isHidden = true // it sat on the meeting point's pin; the map credit (i) stays
        map.tintColor = MapInk.ui("#8A9096") // the map credit, in a quiet grey
        let tap = UITapGestureRecognizer(target: self, action: #selector(tapped(_:)))
        // A double tap still zooms in; a single tap waits to be sure it isn't one.
        for other in map.gestureRecognizers ?? [] {
            if let double = other as? UITapGestureRecognizer, double.numberOfTapsRequired == 2 { tap.require(toFail: double) }
        }
        map.addGestureRecognizer(tap)
    }

    func setDark(_ value: Bool) {
        guard value != dark, let map else { return }
        dark = value
        style = nil
        map.styleURL = MapInk.styleURL(dark: value)
    }

    @objc private func tapped(_ gesture: UITapGestureRecognizer) {
        guard let map, gesture.state == .ended else { return }
        let spot = gesture.location(in: map)
        // A tap on (or near) a pass-through point removes it; anywhere else adds one.
        let near = CGRect(x: spot.x - 22, y: spot.y - 22, width: 44, height: 44)
        if let hit = map.visibleFeatures(in: near, styleLayerIdentifiers: ["shaper-via"]).first,
           let index = (hit.attribute(forKey: "index") as? NSNumber)?.intValue {
            onRemove(index)
            return
        }
        onTap(map.convert(spot, toCoordinateFrom: map))
    }

    func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
        self.style = style
        let route = MLNShapeSource(identifier: "shaper-route", shape: nil, options: nil)
        let pins = MLNShapeSource(identifier: "shaper-markers", shape: nil, options: nil)
        let points = MLNShapeSource(identifier: "shaper-via", shape: nil, options: nil)
        [route, pins, points].forEach(style.addSource)
        MapInk.addRouteLayers(style, id: "shaper-route", source: route, color: MapInk.route, casing: MapInk.routeCasing, width: 5)
        style.addLayer(MapInk.markerLayer(id: "shaper-markers", source: pins, scale: 0.85))
        let dots = MLNCircleStyleLayer(identifier: "shaper-via", source: points)
        dots.circleRadius = NSExpression(forConstantValue: 9)
        dots.circleColor = NSExpression(forConstantValue: UIColor.white)
        dots.circleStrokeColor = NSExpression(forConstantValue: MapInk.ui(MapInk.routeCasing))
        dots.circleStrokeWidth = NSExpression(forConstantValue: 3)
        style.addLayer(dots)
        refresh()
        if let pendingFit { DispatchQueue.main.async { [weak self] in self?.fit(key: pendingFit.key, points: pendingFit.points) } }
    }

    func show(line: [CLLocationCoordinate2D], markers: [RouteMarker], via: [CLLocationCoordinate2D]) {
        self.line = line
        self.markers = markers
        self.via = via
        refresh()
    }

    private func refresh() {
        guard let style else { return }
        (style.source(withIdentifier: "shaper-route") as? MLNShapeSource)?.shape = MapInk.line(line)
        (style.source(withIdentifier: "shaper-markers") as? MLNShapeSource)?.shape = MapInk.markers(markers, style: style)
        let dots: [MLNShape & MLNFeature] = via.enumerated().map { index, point in
            let dot = MLNPointFeature()
            dot.coordinate = point
            dot.attributes = ["index": index]
            return dot
        }
        (style.source(withIdentifier: "shaper-via") as? MLNShapeSource)?.shape = MLNShapeCollectionFeature(shapes: dots)
    }

    /// Fits the whole route when the places change, not on every tap (that would jump about).
    func fit(key: String, points: [CLLocationCoordinate2D]) {
        guard key != fittedKey, let map, let box = MapInk.bounds(points) else { return }
        // Until the map has its size and style, wait (it fits as soon as they're ready).
        guard style != nil, map.bounds.width > 0, map.bounds.height > 0 else {
            pendingFit = (key, points)
            return
        }
        let first = fittedKey.isEmpty
        fittedKey = key
        pendingFit = nil
        map.setVisibleCoordinateBounds(box, edgePadding: UIEdgeInsets(top: 48, left: 24, bottom: 16, right: 24), animated: !first, completionHandler: nil)
    }
}
