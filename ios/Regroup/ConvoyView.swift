import MapKit
import Shared
import SwiftUI

/// The convoy screen: gathering head count, map, regroup banner, quick calls,
/// the Waze / Google Maps hand-off, and End convoy (which switches location off).
struct ConvoyView: View {
    @ObservedObject private var store = ConvoyStore.shared
    @ObservedObject private var location = MyLocation.shared
    @Environment(\.openURL) private var openURL
    @Environment(\.dismiss) private var dismiss
    @State private var camera: MapCameraPosition = .automatic

    var body: some View {
        let state = store.state
        VStack(spacing: 10) {
            StatusBanner(state: state)
            if let prompt = state.myPrompt {
                LeaderPrompt(text: prompt)
            }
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

            if state.isEnded {
                Text("Your location is no longer shared with this convoy.")
                Button("Back to meets") { dismiss() }
                    .buttonStyle(.borderedProminent)
            } else if state.isGathering {
                HStack {
                    Button("Set off now") { ConvoySession.shared.setOff() }
                        .buttonStyle(.borderedProminent)
                    Button("Directions to the start") {
                        openURL(NavigationHandoff.waze(to: state.route.start))
                    }
                    .buttonStyle(.bordered)
                }
            } else {
                HStack {
                    Button("Waze to \(state.nextTargetName)") { openURL(URL(string: state.wazeUrl)!) }
                        .lineLimit(1)
                    Button("Google Maps") { openGoogleMaps(state.googleMapsUrl) }
                }
                .buttonStyle(.borderedProminent)

                HStack {
                    Button("Regroup") { ConvoySession.shared.requestRegroup() }
                    Button("Fuel") { quickCall("Need fuel") }
                    Button("Stop") { quickCall("Need a stop") }
                    Button("Pulled over") { quickCall("Pulled over") }
                }
                .buttonStyle(.bordered)
            }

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
        .toolbar {
            if !state.isEnded {
                Button("End convoy", role: .destructive) { ConvoySession.shared.endConvoy() }
                    .foregroundStyle(.red)
            }
        }
        .onAppear {
            camera = followCamera(state)
            if state.myCarId != nil && !state.isEnded { location.start() }
        }
        // Sharing carries on after this screen closes, until the convoy ends (see MyLocation).
        // Ending the convoy switches location off straight away.
        .onChange(of: state.isEnded) { _, ended in
            if ended { location.stop() } else if state.myCarId != nil { location.start() }
        }
        // A live convoy knows which car is yours only once it has joined, a moment after this screen opens.
        .onChange(of: state.myCarId) { _, carId in
            if carId != nil && !state.isEnded { location.start() }
        }
        // Follow the convoy as it moves, without fighting the driver's own pinch and pan too often.
        .onChange(of: Int(middleMeters(state) / 500)) { camera = followCamera(store.state) }
    }

    private func quickCall(_ text: String) {
        ConvoySession.shared.sendQuickCall(text: text)
    }

    private func myLine(_ state: ConvoyState) -> String {
        if state.isEnded { return "Convoy ended." }
        guard let remaining = state.myRemainingMeters?.doubleValue else {
            return "You're watching this convoy (you haven't said you're going)."
        }
        if state.isGathering {
            if let mine = state.myCarId, state.checkedInIds.contains(mine) {
                return "You're checked in at \(state.meetingPointName)."
            }
            return "You'll be checked in when you reach \(state.meetingPointName)."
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
        if state.isGathering && !state.checkedInIds.contains(car.id) { return .gray }
        return state.cutOffIds.contains(car.id) ? .red : .green
    }

    /// The Google Maps app takes the same directions link (with every stop still ahead)
    /// through its comgooglemapsurl scheme; without the app it opens on the web.
    private func openGoogleMaps(_ webLink: String) {
        let app = URL(string: webLink.replacingOccurrences(of: "https://", with: "comgooglemapsurl://"))!
        if UIApplication.shared.canOpenURL(app) {
            openURL(app)
        } else {
            openURL(URL(string: webLink)!)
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
        .background(background, in: RoundedRectangle(cornerRadius: 12))
    }

    private var background: Color {
        if state.isEnded { return .gray }
        if state.isGathering { return .blue }
        return state.isTogether ? .green : .red
    }
}

/// What you should do when the convoy splits: wait (leader) or catch up (car behind).
private struct LeaderPrompt: View {
    let text: String

    var body: some View {
        HStack {
            Text(text).font(.subheadline)
            Spacer()
            Button("Regroup") { ConvoySession.shared.requestRegroup() }
                .buttonStyle(.borderedProminent)
        }
        .padding(12)
        .background(Color.orange.opacity(0.18), in: RoundedRectangle(cornerRadius: 12))
    }
}
