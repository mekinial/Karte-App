import MapKit
import Shared
import SwiftUI

/// The convoy screen: map, regroup banner, quick calls and the Waze / Google Maps hand-off.
struct ConvoyView: View {
    @ObservedObject private var store = ConvoyStore.shared
    @StateObject private var location = MyLocation()
    @Environment(\.openURL) private var openURL
    @State private var camera: MapCameraPosition = .automatic

    var body: some View {
        let state = store.state
        VStack(spacing: 10) {
            StatusBanner(state: state)
            Text(myLine(state))
                .font(.caption)
                .frame(maxWidth: .infinity, alignment: .leading)

            Map(position: $camera) {
                MapPolyline(coordinates: state.route.points.map(coordinate))
                    .stroke(.blue, lineWidth: 4)
                ForEach(state.cars, id: \.id) { car in
                    Annotation(car.driver, coordinate: position(of: car, in: state)) {
                        Circle()
                            .fill(color(of: car, in: state))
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
                Button("Need fuel") { ConvoySimulator.shared.sendQuickCall(from: ConvoySimulator.shared.ME, text: "Need fuel") }
                Button("Need a stop") { ConvoySimulator.shared.sendQuickCall(from: ConvoySimulator.shared.ME, text: "Need a stop") }
            }
            .buttonStyle(.bordered)

            VStack(alignment: .leading, spacing: 2) {
                ForEach(Array(state.messages.prefix(2)), id: \.self) { message in
                    Text(message).font(.caption)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding()
        .navigationTitle(state.title)
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            camera = followCamera(state)
            if state.myCarId != nil { location.start() }
        }
        .onDisappear { location.stop() }
        // Follow the convoy as it moves, without fighting the driver's own pinch and pan too often.
        .onChange(of: Int(middleMeters(state) / 500)) { camera = followCamera(store.state) }
    }

    private func myLine(_ state: ConvoyState) -> String {
        guard let remaining = state.myRemainingMeters?.doubleValue else {
            return "You're watching this convoy (you haven't said you're going)."
        }
        let source: String
        if state.myPositionFromGps {
            source = "your position is from GPS"
        } else if location.status == .denied {
            source = "location is off, so your car is simulated"
        } else if location.status == .waiting {
            source = "waiting for GPS, your car is simulated"
        } else {
            source = "you're away from the route, so your car is simulated"
        }
        return "\(ConvoyKt.formatDistance(meters: remaining)) to \(state.destinationName) · \(source)"
    }

    private func color(of car: Car, in state: ConvoyState) -> Color {
        if car.id == state.myCarId { return .blue }
        if state.signalLostIds.contains(car.id) { return .gray }
        return state.cutOffIds.contains(car.id) ? .red : .green
    }

    private func openGoogleMaps(to place: LatLng) {
        let app = NavigationHandoff.googleMapsApp(to: place)
        if UIApplication.shared.canOpenURL(app) {
            openURL(app)
        } else {
            openURL(NavigationHandoff.googleMapsWeb(to: place))
        }
    }

    private func middleMeters(_ state: ConvoyState) -> Double {
        let cars = state.carsInOrder
        return cars.isEmpty ? 0 : cars[cars.count / 2].metersAlongRoute
    }

    private func followCamera(_ state: ConvoyState) -> MapCameraPosition {
        let center = coordinate(state.route.pointAt(distance: middleMeters(state)))
        return .region(MKCoordinateRegion(center: center, span: MKCoordinateSpan(latitudeDelta: 0.04, longitudeDelta: 0.04)))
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
