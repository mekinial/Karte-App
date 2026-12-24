import MapLibre
import Shared
import SwiftUI

/// The maps drivers saved for meets with little signal, as on Android (OfflineMaps.kt); OfflineRoute in
/// /shared decides what's saved and says why. MapLibre keeps them beside its usual cache and uses them by
/// itself, on the phone and on CarPlay. Everything here runs on the main thread, as MapLibre asks.
final class OfflineMaps: ObservableObject {
    static let shared = OfflineMaps()

    enum State: Equatable {
        case saving(done: Int64, needed: Int64)
        /// `route` is the route it was saved for: an organiser may have changed it since.
        case saved(bytes: Int64, route: String)
        case failed
    }

    /// What's kept with each saved map.
    private struct About: Codable {
        let meet: String
        let route: String
        let starts: Int64
    }

    /// By meet id; nothing for a meet whose map was never saved.
    @Published private(set) var states: [String: State] = [:]
    private var packs: [String: MLNOfflinePack] = [:]
    private var routes: [String: String] = [:]
    private var watching: NSKeyValueObservation?
    private var loaded = false
    private var waiting: [() -> Void] = []

    private init() {
        NotificationCenter.default.addObserver(forName: .MLNOfflinePackProgressChanged, object: nil, queue: .main) { [weak self] note in
            if let pack = note.object as? MLNOfflinePack { self?.changed(pack) }
        }
    }

    /// Finds what was saved earlier, carries on with a download the app was closed during, and deletes the
    /// maps of drives long over. By date, never because a meet isn't in the list: opened with no signal the
    /// list may be short, and that's exactly when the map is needed.
    func load(then: @escaping () -> Void = {}) {
        if loaded { return then() }
        waiting.append(then)
        guard watching == nil else { return }
        watching = MLNOfflineStorage.shared.observe(\.packs, options: [.initial]) { [weak self] storage, _ in
            guard let self, !self.loaded, let found = storage.packs else { return }
            self.loaded = true
            // Not inside the notice itself: changing the list there would call this again.
            DispatchQueue.main.async { self.take(found) }
        }
    }

    private func take(_ found: [MLNOfflinePack]) {
        watching = nil
        for pack in found where pack.state != .invalid {
            guard let about = try? JSONDecoder().decode(About.self, from: pack.context), packs[about.meet] == nil,
                  !OfflineRoute.shared.isOver(startsAtEpochMs: about.starts, nowEpochMs: Self.now) else {
                MLNOfflineStorage.shared.removePack(pack, withCompletionHandler: nil)
                continue
            }
            packs[about.meet] = pack
            routes[about.meet] = about.route
            pack.resume() // finds out how far it is, and finishes it
        }
        if packs.isEmpty { OfflineRoute.shared.unpin() }
        let next = waiting
        waiting = []
        next.forEach { $0() }
    }

    /// Only ever from the driver's own tap: OpenFreeMap's terms.
    func save(_ meet: Meet) {
        if case .saving = states[meet.id] { return }
        states[meet.id] = .saving(done: 0, needed: 0)
        load { [self] in
            Task { @MainActor in await download(meet) }
        }
    }

    @MainActor
    private func download(_ meet: Meet) async {
        forget(meet.id)
        Task { _ = try? await ConvoySession.shared.keepRoad(route: meet.route) } // the speed limits, cameras and stops too
        // While another map is saved, this one uses the same tiles' version, so both stay findable.
        if packs.isEmpty || !OfflineRoute.shared.isPinned {
            guard let list = await Self.fetch(OfflineRoute.shared.TILE_LIST_URL), OfflineRoute.shared.pin(tileList: list) else {
                states[meet.id] = .failed
                return
            }
        }
        guard case .saving = states[meet.id] else { return } // "Stop" meanwhile
        let points = meet.route.points
        let (lines, zoom, route) = await Task.detached {
            (OfflineRoute.shared.lines(points: points), OfflineRoute.shared.maxZoom(points: points), OfflineRoute.shared.routeId(points: points))
        }.value
        let about = About(meet: meet.id, route: route, starts: meet.startsAtEpochMs)
        guard let style = Self.pinned("karte-day"), let url = URL(string: OfflineRoute.shared.styleUrl()), let context = try? JSONEncoder().encode(about) else {
            states[meet.id] = .failed
            return
        }
        let now = Date()
        MLNOfflineStorage.shared.preload(
            Data(style.utf8), for: url, modifiedOn: now,
            expiresOn: now.addingTimeInterval(Double(OfflineRoute.shared.KEEP_STYLE_MS) / 1000), eTag: nil, mustRevalidate: false
        )
        let shape = MLNMultiPolyline(polylines: lines.map { line in
            let at = line.map(MapInk.coordinate)
            return MLNPolyline(coordinates: at, count: UInt(at.count))
        })
        let region = MLNShapeOfflineRegion(styleURL: url, shape: shape, fromZoomLevel: 0, toZoomLevel: Double(zoom))
        MLNOfflineStorage.shared.addPack(for: region, withContext: context) { [weak self] pack, _ in
            DispatchQueue.main.async {
                guard let self else { return }
                guard let pack else { return self.states[meet.id] = .failed }
                guard case .saving = self.states[meet.id] else { // "Stop" meanwhile
                    MLNOfflineStorage.shared.removePack(pack, withCompletionHandler: nil)
                    return
                }
                self.packs[meet.id] = pack
                self.routes[meet.id] = route
                pack.resume()
            }
        }
    }

    func remove(_ meetId: String) {
        forget(meetId)
        states[meetId] = nil
        if packs.isEmpty { OfflineRoute.shared.unpin() } // back to the newest map
    }

    private func forget(_ meetId: String) {
        guard let pack = packs.removeValue(forKey: meetId) else { return }
        routes[meetId] = nil
        MLNOfflineStorage.shared.removePack(pack, withCompletionHandler: nil)
    }

    private func changed(_ pack: MLNOfflinePack) {
        // One that's been removed must not be touched again: MapLibre throws.
        guard let meet = packs.first(where: { $0.value === pack })?.key, pack.state != .invalid else { return }
        let progress = pack.progress
        // The size limit is OpenFreeMap's. The coarser levels come first, so what's missing is detail.
        let full = Int64(progress.countOfBytesCompleted) >= OfflineRoute.shared.MAX_BYTES
        if pack.state == .complete || full {
            if pack.state == .active { pack.suspend() }
            states[meet] = .saved(bytes: Int64(progress.countOfBytesCompleted), route: routes[meet] ?? "")
        } else {
            let known = progress.maximumResourcesExpected != UInt64.max
            states[meet] = .saving(done: Int64(progress.countOfResourcesCompleted), needed: known ? Int64(progress.countOfResourcesExpected) : 0)
        }
    }

    // MARK: The style with the saved tiles

    private static var written: [String: URL] = [:]

    /// Karte's day or night style with the tiles a map was saved with, as a file; nil while none is saved.
    static func pinnedStyle(_ name: String) -> URL? {
        guard OfflineRoute.shared.isPinned, let style = pinned(name) else { return nil }
        let version = String(OfflineRoute.shared.styleUrl().split(separator: "=").last ?? "")
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("\(name)-\(version).json")
        if written[name] == file, FileManager.default.fileExists(atPath: file.path) { return file }
        guard (try? Data(style.utf8).write(to: file, options: .atomic)) != nil else { return nil }
        written[name] = file
        return file
    }

    private static func pinned(_ name: String) -> String? {
        guard let url = Bundle.main.url(forResource: name, withExtension: "json"), let style = try? String(contentsOf: url, encoding: .utf8) else { return nil }
        return OfflineRoute.shared.pinned(style: style)
    }

    private static func fetch(_ address: String) async -> String? {
        guard let url = URL(string: address) else { return nil }
        var request = URLRequest(url: url, timeoutInterval: 15)
        request.setValue("Karte (convoy app)", forHTTPHeaderField: "User-Agent")
        guard let (data, answer) = try? await URLSession.shared.data(for: request), (answer as? HTTPURLResponse)?.statusCode == 200 else { return nil }
        return String(data: data, encoding: .utf8)
    }

    private static var now: Int64 { Int64(Date().timeIntervalSince1970 * 1000) }
}

/// "Save map for offline" on a meet's page, under its route.
struct OfflineMapRow: View {
    let meet: Meet
    @ObservedObject private var maps = OfflineMaps.shared

    var body: some View {
        let state = maps.states[meet.id]
        switch state {
        case .saving(let done, let needed):
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 6) {
                    Text(OfflineRoute.shared.savingText(done: done, needed: needed)).font(.subheadline)
                    ProgressView(value: needed > 0 ? min(1, Double(done) / Double(needed)) : 0)
                }
                Button("Stop") { maps.remove(meet.id) }.buttonStyle(.borderless)
            }
            .frame(minHeight: 44)
        case .saved(let bytes, let route) where meet.savedCopy || route == OfflineRoute.shared.routeId(points: meet.route.points):
            // A copy kept on the phone has a rougher line for the same route, so only the real one can tell it has changed.
            HStack {
                Label(OfflineRoute.shared.savedText(bytes: bytes), systemImage: "checkmark").font(.subheadline)
                Spacer(minLength: 8)
                Button("Remove") { maps.remove(meet.id) }.buttonStyle(.borderless)
            }
            .frame(minHeight: 44)
        default:
            if !meet.savedCopy {
                VStack(alignment: .leading, spacing: 2) {
                    Button(label(state)) { maps.save(meet) }
                        .buttonStyle(.borderless)
                        .frame(minHeight: 36)
                    Text(state == .failed ? OfflineRoute.shared.FAILED_TEXT : OfflineRoute.shared.SAVE_HINT)
                        .font(.footnote)
                        .foregroundStyle(state == .failed ? Brand.redText : Brand.quietText)
                }
            }
        }
    }

    private func label(_ state: OfflineMaps.State?) -> String {
        if case .saved = state { return OfflineRoute.shared.SAVE_AGAIN_LABEL }
        return OfflineRoute.shared.SAVE_LABEL
    }
}
