import Foundation
import Shared

/// Links that hand turn-by-turn directions to Waze or Google Maps.
/// The phone opens them with UIApplication; CarPlay opens them through its scene.
enum NavigationHandoff {
    /// Opens the Waze app if installed, otherwise the Waze website.
    static func waze(to place: LatLng) -> URL {
        URL(string: "https://waze.com/ul?ll=\(place.lat),\(place.lng)&navigate=yes")!
    }

    /// Waze's own link, used on the car screen where web links can't open.
    static func wazeApp(to place: LatLng) -> URL {
        URL(string: "waze://?ll=\(place.lat),\(place.lng)&navigate=yes")!
    }

    static func googleMapsApp(to place: LatLng) -> URL {
        URL(string: "comgooglemaps://?daddr=\(place.lat),\(place.lng)&directionsmode=driving")!
    }

    static func googleMapsWeb(to place: LatLng) -> URL {
        URL(string: "https://www.google.com/maps/dir/?api=1&destination=\(place.lat),\(place.lng)&travelmode=driving")!
    }
}
