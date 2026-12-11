import MapKit
import Shared
import SwiftUI

/// The phone screen: convoy map, regroup banner, quick calls and the Waze / Google Maps hand-off.
struct ContentView: View {
    @ObservedObject private var store = ConvoyStore.shared
    @Environment(\.openURL) private var openURL

    var body: some View {
        let state = store.state
        VStack(spacing: 10) {
            StatusBanner(state: state)

            Map(initialPosition: startPosition(state)) {
                MapPolyline(coordinates: state.route.points.map(coordinate))
                    .stroke(.blue, lineWidth: 4)
                ForEach(state.cars, id: \.id) { car in
                    Annotation(car.driver, coordinate: position(of: car, in: state)) {
                        Circle()
                            .fill(state.cutOffIds.contains(car.id) ? Color.red : Color.green)
                            .stroke(.white, lineWidth: 2)
                            .frame(width: 18, height: 18)
                    }
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: 12))

            HStack {
                Button("Open in Waze") {
                    openURL(NavigationHandoff.waze(to: state.destination))
                }
                Button("Open in Google Maps") {
                    openGoogleMaps(to: state.destination)
                }
            }
            .buttonStyle(.borderedProminent)

            HStack {
                Button("Regroup") { ConvoySimulator.shared.requestRegroup() }
                Button("Need fuel") { ConvoySimulator.shared.sendQuickCall(from: "You", text: "Need fuel") }
                Button("Need a stop") { ConvoySimulator.shared.sendQuickCall(from: "You", text: "Need a stop") }
            }
            .buttonStyle(.bordered)

            VStack(alignment: .leading, spacing: 2) {
                ForEach(Array(state.messages.prefix(3)), id: \.self) { message in
                    Text(message).font(.caption)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding()
    }

    private func openGoogleMaps(to place: LatLng) {
        let app = NavigationHandoff.googleMapsApp(to: place)
        if UIApplication.shared.canOpenURL(app) {
            openURL(app)
        } else {
            openURL(NavigationHandoff.googleMapsWeb(to: place))
        }
    }

    private func startPosition(_ state: ConvoyState) -> MapCameraPosition {
        let start = coordinate(state.route.points.first!)
        return .region(MKCoordinateRegion(center: start, span: MKCoordinateSpan(latitudeDelta: 0.15, longitudeDelta: 0.15)))
    }

    private func position(of car: Car, in state: ConvoyState) -> CLLocationCoordinate2D {
        coordinate(state.route.pointAt(distance: car.metersAlongRoute))
    }

    private func coordinate(_ point: LatLng) -> CLLocationCoordinate2D {
        CLLocationCoordinate2D(latitude: point.lat, longitude: point.lng)
    }
}

private struct StatusBanner: View {
    let state: ConvoyState

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(state.statusTitle).font(.headline)
            Text(state.statusDetail).font(.subheadline)
        }
        .foregroundStyle(.white)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .background(state.isTogether ? Color.green : Color.red, in: RoundedRectangle(cornerRadius: 12))
    }
}
