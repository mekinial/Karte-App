import MapKit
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
    @State private var camera: MapCameraPosition = .automatic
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
                    .clipShape(RoundedRectangle(cornerRadius: 14))
                Text(RouteShaping.shared.summary(draft: draft, fetched: line, fetching: fetching))
                    .font(.subheadline)
                ForEach([RouteShaping.shared.startWarning(draft: draft), problem].compactMap { $0 }, id: \.self) {
                    Text($0).font(.subheadline).foregroundStyle(.red)
                }
                HStack(spacing: 8) {
                    if loaded == nil {
                        Button("Undo point") { via = Array(via.dropLast()) }
                            .disabled(via.isEmpty)
                        if !via.isEmpty {
                            Button("Fastest way") { via = []; problem = nil }
                        }
                        Button("Load GPX file") { picking = true }
                    } else {
                        Button("Remove loaded route") { loaded = nil }
                    }
                }
                .buttonStyle(.bordered)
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
                .foregroundStyle(.secondary)
        }
    }

    private func map(start: Place, finish: Place, shown: [LatLng]) -> some View {
        let markers = ConvoyKt.routeMarkersFor(meetingPoint: start, stops: stops, finish: finish)
        let points = loaded == nil ? via : []
        return MapReader { proxy in
            Map(position: $camera, interactionModes: [.pan, .zoom]) {
                RouteLine(points: shown.map(MapInk.coordinate), color: MapInk.route, casing: MapInk.routeCasing, width: 5)
                ForEach(Array(markers.enumerated()), id: \.offset) { _, marker in
                    Annotation(marker.name, coordinate: MapInk.coordinate(marker.location), anchor: .bottom) {
                        PlaceMarker(kind: marker.kind).scaleEffect(0.85, anchor: .bottom)
                    }
                    .annotationTitles(.hidden)
                }
                ForEach(Array(points.enumerated()), id: \.offset) { index, point in
                    Annotation("Pass-through point", coordinate: MapInk.coordinate(point)) {
                        Circle()
                            .fill(.white)
                            .overlay(Circle().stroke(MapInk.routeCasing, lineWidth: 3))
                            .frame(width: 18, height: 18)
                            .padding(10)
                            .contentShape(Rectangle())
                            .onTapGesture {
                                problem = nil
                                via = via.enumerated().filter { $0.offset != index }.map(\.element)
                            }
                            .accessibilityLabel("Pass-through point \(index + 1). Tap to remove.")
                    }
                    .annotationTitles(.hidden)
                }
            }
            .mapStyle(.standard(emphasis: .muted, pointsOfInterest: .excludingAll))
            .onTapGesture { tap in
                guard loaded == nil, let spot = proxy.convert(tap, from: .local) else { return }
                if RouteShaping.shared.room(draft: draft) <= 0 {
                    problem = RouteShaping.shared.tooMany(draft: draft)
                } else {
                    problem = nil
                    via = via + [LatLng(lat: spot.latitude, lng: spot.longitude)]
                }
            }
        }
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
        var rect = MKMapRect.null
        for p in shown + [start?.location, finish?.location].compactMap({ $0 }) {
            let m = MKMapPoint(MapInk.coordinate(p))
            rect = rect.union(MKMapRect(x: m.x, y: m.y, width: 1, height: 1))
        }
        let padX = rect.width * 0.12 + 300
        let padY = rect.height * 0.12 + 300
        camera = .rect(MKMapRect(x: rect.minX - padX, y: rect.minY - padY * 2, width: rect.width + padX * 2, height: rect.height + padY * 3))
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
