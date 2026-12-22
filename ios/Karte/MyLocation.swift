import CoreLocation
import Shared

/// Feeds the phone's GPS into the convoy from Start convoy until the convoy ends, also when the
/// app is in the background (Waze or Google Maps in front, or the screen off). iOS shows the blue
/// location pill while it runs. Only "While Using" permission is needed, because sharing always
/// starts while the app is open.
final class MyLocation: NSObject, ObservableObject, CLLocationManagerDelegate {
    enum Status { case waiting, tracking, denied }

    static let shared = MyLocation()

    @Published private(set) var status: Status = .waiting
    /// True from Start convoy until the convoy ends: the meet list then offers a way back to it.
    @Published private(set) var sharing = false
    private let manager = CLLocationManager()
    private var running = false
    private var watcher: Watcher?
    /// Keeps iOS from suspending the location updates in the background (iOS 17+); held while sharing.
    private var background: CLBackgroundActivitySession?

    private override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyBestForNavigation
        // Every fix on the road: the last metres of braking, and standing still, have to be seen too, or
        // a sudden stop is missed and a car at a long red light seems to have lost its signal.
        manager.distanceFilter = kCLDistanceFilterNone
        manager.activityType = .automotiveNavigation
        manager.pausesLocationUpdatesAutomatically = false
        // Once sharing has started, the shared convoy decides: it carries on while your car is in a
        // convoy that hasn't ended (also when a live join finishes after you left the screen), and
        // stops however the convoy ended (this phone, the organiser, or CarPlay) or when you switch to
        // a convoy you're not driving in.
        watcher = ConvoySession.shared.watch { [weak self] _ in
            let wanted = ConvoySession.shared.wantsLocation()
            DispatchQueue.main.async {
                guard let self, self.sharing else { return }
                if wanted { self.start() } else { self.stop() }
            }
            // Ease off the GPS while gathering or stopped, to save battery.
            let ms = ConvoySession.shared.gpsIntervalMs()
            DispatchQueue.main.async { self?.pace(ms) }
        }
    }

    func start() {
        guard !running else { return }
        running = true
        sharing = true
        switch manager.authorizationStatus {
        case .notDetermined: manager.requestWhenInUseAuthorization()
        case .denied, .restricted: status = .denied
        default: begin()
        }
    }

    /// Asks for "While Using" location without sharing anything (in-app directions for someone only watching).
    func askPermission() {
        manager.requestWhenInUseAuthorization()
    }

    func stop() {
        running = false
        sharing = false
        manager.stopUpdatingLocation()
        manager.allowsBackgroundLocationUpdates = false
        background?.invalidate()
        background = nil
        status = .waiting
    }

    private var pacedMs: Int64 = 2000

    /// Quick fixes on the road (turn-by-turn needs them); coarser and rarer while gathering or stopped.
    private func pace(_ ms: Int64) {
        guard ms != pacedMs else { return }
        pacedMs = ms
        let onTheRoad = ms <= 2000
        manager.desiredAccuracy = onTheRoad ? kCLLocationAccuracyBestForNavigation : kCLLocationAccuracyNearestTenMeters
        manager.distanceFilter = onTheRoad ? kCLDistanceFilterNone : 15
    }

    private func begin() {
        guard running else { return }
        manager.allowsBackgroundLocationUpdates = true // needs the "location" background mode (project.yml)
        manager.showsBackgroundLocationIndicator = true
        if background == nil { background = CLBackgroundActivitySession() }
        manager.startUpdatingLocation()
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        switch manager.authorizationStatus {
        case .authorizedWhenInUse, .authorizedAlways: begin()
        case .denied, .restricted: status = .denied
        default: break
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard running, let fix = locations.last else { return }
        // A rough or old fix (between tall buildings, or a cached one) would make the car jump on the
        // others' maps and read as a burst of speed, then a sudden stop. A negative accuracy means no fix.
        let ageMs = Int64(-fix.timestamp.timeIntervalSinceNow * 1000)
        guard fix.horizontalAccuracy >= 0, GpsFix.shared.usable(accuracyMeters: fix.horizontalAccuracy, ageMs: ageMs) else { return }
        status = .tracking
        // The GPS's own speed (negative when it has none) is steadier than one worked out from two fixes.
        let speedKmh = fix.speed >= 0 ? fix.speed * 3.6 : -1
        _ = ConvoySession.shared.updateMyFix(position: LatLng(lat: fix.coordinate.latitude, lng: fix.coordinate.longitude), gpsSpeedKmh: speedKmh, ageMs: ageMs)
    }
}
