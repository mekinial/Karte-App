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
    private let manager = CLLocationManager()
    private var running = false
    private var watcher: Watcher?

    private override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyBestForNavigation
        manager.distanceFilter = 5
        manager.activityType = .automotiveNavigation
        manager.pausesLocationUpdatesAutomatically = false
        // Stop as soon as the convoy ends, however it ended (this phone, the organiser, or CarPlay).
        // Only a change to "ended" counts, so an old ended convoy can't stop a new one.
        var wasEnded = ConvoySession.shared.current().isEnded
        watcher = ConvoySession.shared.watch { [weak self] state in
            let ended = state.isEnded
            if ended && !wasEnded { DispatchQueue.main.async { self?.stop() } }
            wasEnded = ended
        }
    }

    func start() {
        running = true
        switch manager.authorizationStatus {
        case .notDetermined: manager.requestWhenInUseAuthorization()
        case .denied, .restricted: status = .denied
        default: begin()
        }
    }

    func stop() {
        running = false
        manager.stopUpdatingLocation()
        manager.allowsBackgroundLocationUpdates = false
        status = .waiting
    }

    private func begin() {
        guard running else { return }
        manager.allowsBackgroundLocationUpdates = true // needs the "location" background mode (project.yml)
        manager.showsBackgroundLocationIndicator = true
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
        status = .tracking
        _ = ConvoySession.shared.updateMyPosition(position: LatLng(lat: fix.coordinate.latitude, lng: fix.coordinate.longitude))
    }
}
