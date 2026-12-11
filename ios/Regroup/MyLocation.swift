import CoreLocation
import Shared

/// Feeds the phone's GPS into the convoy while the convoy screen is open.
/// Later: keep sharing in the background (needs the "location" background mode and Always permission).
final class MyLocation: NSObject, ObservableObject, CLLocationManagerDelegate {
    enum Status { case waiting, tracking, denied }

    @Published private(set) var status: Status = .waiting
    private let manager = CLLocationManager()

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyBestForNavigation
        manager.distanceFilter = 5
        manager.activityType = .automotiveNavigation
    }

    func start() {
        switch manager.authorizationStatus {
        case .notDetermined: manager.requestWhenInUseAuthorization()
        case .denied, .restricted: status = .denied
        default: manager.startUpdatingLocation()
        }
    }

    func stop() { manager.stopUpdatingLocation() }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        switch manager.authorizationStatus {
        case .authorizedWhenInUse, .authorizedAlways: manager.startUpdatingLocation()
        case .denied, .restricted: status = .denied
        default: break
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let fix = locations.last else { return }
        status = .tracking
        _ = ConvoySimulator.shared.updateMyPosition(position: LatLng(lat: fix.coordinate.latitude, lng: fix.coordinate.longitude))
    }
}
