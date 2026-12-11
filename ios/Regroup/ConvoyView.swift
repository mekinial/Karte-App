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
                // A dark casing under a bright line, so the route reads over 3D buildings.
                MapPolyline(coordinates: state.route.points.map(coordinate))
                    .stroke(Color(red: 0.04, green: 0.24, blue: 0.12).opacity(0.6), style: StrokeStyle(lineWidth: 10, lineCap: .round, lineJoin: .round))
                MapPolyline(coordinates: state.route.points.map(coordinate))
                    .stroke(Color(red: 0.17, green: 0.83, blue: 0.43), style: StrokeStyle(lineWidth: 5, lineCap: .round, lineJoin: .round))
                ForEach(state.cars, id: \.id) { car in
                    Annotation(car.driver, coordinate: position(of: car, in: state)) {
                        Circle()
                            .fill(color(of: car, in: state))
                            .stroke(.white, lineWidth: 2)
                            .frame(width: 18, height: 18)
                    }
                }
            }
            // Apple's own 3D map: real buildings and terrain where Apple has them, free with MapKit.
            .mapStyle(.standard(elevation: .realistic, pointsOfInterest: .excludingAll, showsTraffic: true))
            .mapControls { MapCompass(); MapPitchToggle() }
            .clipShape(RoundedRectangle(cornerRadius: 16))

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
        .onChange(of: Int(middleMeters(state) / 150)) {
            withAnimation(.easeInOut(duration: 0.9)) { camera = followCamera(store.state) }
        }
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
        if car.id == state.myCarId { return Brand.gathering }
        if state.signalLostIds.contains(car.id) { return .gray }
        if state.isGathering && !state.checkedInIds.contains(car.id) { return .gray }
        return state.cutOffIds.contains(car.id) ? Brand.cutOff : Brand.together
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

    /// Tilted 3D view behind the middle of the convoy, facing the way it drives.
    private func followCamera(_ state: ConvoyState) -> MapCameraPosition {
        let m = middleMeters(state)
        let at = state.route.pointAt(distance: m)
        let ahead = state.route.pointAt(distance: m + 120)
        let gathering = state.isGathering
        return .camera(MapCamera(
            centerCoordinate: coordinate(at),
            distance: gathering ? 900 : 1400,
            heading: gathering ? 0 : bearing(from: at, to: ahead),
            pitch: gathering ? 45 : 60
        ))
    }

    private func bearing(from a: LatLng, to b: LatLng) -> Double {
        let lat1 = a.lat * .pi / 180, lat2 = b.lat * .pi / 180
        let dLng = (b.lng - a.lng) * .pi / 180
        let y = sin(dLng) * cos(lat2)
        let x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLng)
        return (atan2(y, x) * 180 / .pi + 360).truncatingRemainder(dividingBy: 360)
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
        if state.isEnded { return Brand.ended }
        if state.isGathering { return Brand.gathering }
        return state.isTogether ? Brand.together : Brand.cutOff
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
        .foregroundStyle(Brand.onWarning)
        .background(Brand.warningSurface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }
}
