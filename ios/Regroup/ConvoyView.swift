import MapKit
import Shared
import SwiftUI

/// The convoy screen: gathering head count, map, regroup banner, quick calls,
/// the Waze / Google Maps hand-off, and End convoy (which switches location off).
struct ConvoyView: View {
    @ObservedObject private var store = ConvoyStore.shared
    @ObservedObject private var location = MyLocation.shared
    @ObservedObject private var nav = TurnByTurn.shared
    @Environment(\.openURL) private var openURL
    @EnvironmentObject private var router: Router
    @State private var camera: MapCameraPosition = .automatic
    /// Which way the map faces (degrees from north), so arrows and car pointers can turn to match it.
    @State private var mapHeading: Double = 0
    @State private var panelHeight: CGFloat = 220
    /// The End / Leave question is showing.
    @State private var askEnd = false
    @Environment(\.verticalSizeClass) private var verticalSize

    /// Sideways the screen is short, so the controls move to a side panel and the map keeps its height.
    private var sideways: Bool { verticalSize == .compact }

    var body: some View {
        let state = store.state
        // Sat-nav layout: the 3D map fills the screen, the convoy's status floats on top and the
        // controls sit in a panel at the bottom. Both are safe-area insets, so the map keeps the
        // convoy centred in the part you can see.
        Map(position: $camera) {
            // Road every car has driven: faded, so the eye goes to what's ahead.
            if state.drivenLine.count >= 2 {
                MapPolyline(coordinates: state.drivenLine.map(coordinate))
                    .stroke(MapInk.driven.opacity(0.8), style: StrokeStyle(lineWidth: 5, lineCap: .round, lineJoin: .round))
            }
            // The road ahead: a bright line on a dark casing, so it reads over 3D buildings.
            RouteLine(points: state.aheadLine.map(coordinate), color: MapInk.route, casing: MapInk.routeCasing, width: 5)
            // Arrows along the road ahead, turned to match the map.
            ForEach(Array(state.aheadArrows.enumerated()), id: \.offset) { _, arrow in
                Annotation("", coordinate: coordinate(arrow.location), anchor: .center) {
                    Image(systemName: "chevron.up")
                        .font(.system(size: 9, weight: .heavy))
                        .foregroundStyle(.white)
                        .rotationEffect(.degrees(arrow.heading - mapHeading))
                }
                .annotationTitles(.hidden)
            }
            // The stretch the convoy covers, last car to front car: green together, amber spread out.
            RouteLine(
                points: state.convoyLine.map(coordinate),
                color: state.isTogether ? MapInk.route : MapInk.spread,
                casing: state.isTogether ? MapInk.routeCasing : MapInk.spreadCasing,
                width: 8
            )
            // The meeting point, each stop and the finish, and any police or hazards reported.
            ForEach(Array(state.mapMarkers.enumerated()), id: \.offset) { _, marker in
                Annotation(marker.name, coordinate: coordinate(marker.location), anchor: .bottom) {
                    PlaceMarker(kind: marker.kind)
                }
                .annotationTitles(.hidden)
            }
            // Your turn-by-turn directions, in blue (your colour).
            if nav.guidance.line.count >= 2 {
                MapPolyline(coordinates: nav.guidance.line)
                    .stroke(Brand.gathering, style: StrokeStyle(lineWidth: 5, lineCap: .round, lineJoin: .round))
            }
            // With directions on, show where you are even when you're only watching the convoy.
            if nav.guidance.active, state.myCarId == nil, let me = nav.guidance.me {
                Annotation("You", coordinate: me) {
                    Circle().fill(Brand.gathering).stroke(.white, lineWidth: 2.5).frame(width: 22, height: 22).shadow(radius: 2)
                }
            }
            // Each car: a badge with the driver's initial and a pointer turned the way it drives.
            // The cars glide to each new position (ConvoyStore animates the change).
            let labels = state.mapLabels
            let hidden = state.mapHiddenIds // cars stacked under the one ahead, as at the meeting point
            ForEach(state.cars.filter { !hidden.contains($0.id) }, id: \.id) { car in
                // The name sits beside the badge, not under it: cars follow each other along the road,
                // so a name drawn underneath lands on the next car's badge.
                let label = labels[car.id] ?? ""
                let big = car.id == state.myCarId
                Annotation("", coordinate: position(of: car, in: state)) {
                    CarBadge(
                        initial: String(car.driver.trimmingCharacters(in: .whitespaces).prefix(1)).uppercased(),
                        color: color(of: car, in: state),
                        big: big,
                        pointing: state.isGathering ? nil : state.headingOf(car: car) - mapHeading
                    )
                    .overlay(alignment: .leading) {
                        if !label.isEmpty {
                            CarName(text: label).offset(x: CarBadge.labelOffset(big: big))
                        }
                    }
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(label.isEmpty ? car.driver : label)
                }
                .annotationTitles(.hidden)
            }
        }
        // Apple's own 3D map: real buildings and terrain where Apple has them, free with MapKit.
        // Muted colours, so the route and the cars stand out; MapKit switches to its night map in dark mode.
        .mapStyle(.standard(elevation: .realistic, emphasis: .muted, pointsOfInterest: .excludingAll, showsTraffic: true))
        .onMapCameraChange(frequency: .continuous) { context in mapHeading = context.camera.heading }
        .mapControls { MapPitchToggle() }
        .safeAreaInset(edge: .top) {
            VStack(spacing: 8) {
                if nav.guidance.active {
                    DirectionsCard(guidance: nav.guidance)
                }
                StatusBanner(state: state, compact: nav.guidance.active)
                if let note = state.connectionNote {
                    Text(note).font(.subheadline).foregroundStyle(.white)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 16).padding(.vertical, 10)
                        .background(Brand.ended, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                }
                if let ahead = state.reportAhead {
                    ReportNote(ahead: ahead)
                }
                if let prompt = state.myPrompt {
                    LeaderPrompt(text: prompt)
                }
            }
            .padding(.horizontal, 12)
            .padding(.top, 4)
        }
        .safeAreaInset(edge: .bottom) {
            if !sideways {
                // On a small iPhone or with large text the controls scroll, so the map keeps at least half the screen.
                // The panel is as tall as its controls (measured), and scrolls only past half the screen.
                ScrollView {
                    controls(state)
                        .padding(.horizontal, 16)
                        .padding(.top, 14)
                        .padding(.bottom, 8)
                        .background(GeometryReader { g in Color.clear.preference(key: PanelHeight.self, value: g.size.height) })
                }
                    .scrollBounceBehavior(.basedOnSize)
                    .onPreferenceChange(PanelHeight.self) { panelHeight = $0 }
                    .frame(height: min(panelHeight, UIScreen.main.bounds.height * 0.5))
                    .frame(maxWidth: .infinity)
                    // The panel runs down under the home indicator, so the map doesn't show through a gap below it.
                    .background {
                        UnevenRoundedRectangle(topLeadingRadius: 26, topTrailingRadius: 26, style: .continuous)
                            .fill(.regularMaterial)
                            .ignoresSafeArea(edges: .bottom)
                    }
            }
        }
        // Sideways: the same controls in a panel down the left, the full height of the screen.
        .safeAreaInset(edge: .leading, spacing: 0) {
            if sideways {
                ScrollView {
                    controls(state).padding(16)
                }
                // The last control scrolls clear of the home indicator instead of sitting under it.
                .contentMargins(.bottom, 28, for: .scrollContent)
                .frame(width: 330)
                .background {
                    UnevenRoundedRectangle(bottomTrailingRadius: 26, topTrailingRadius: 26, style: .continuous)
                        .fill(.regularMaterial)
                        .ignoresSafeArea(edges: .vertical)
                }
            }
        }
        .navigationTitle(state.title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(.visible, for: .navigationBar)
        .toolbar {
            if !state.isEnded {
                // Never one tap: the organiser ends it for everyone, anyone else leaves. Both ask first.
                Button(EndConvoyText.shared.forState(state: state, practice: !ConvoySession.shared.isLive).button, role: .destructive) { askEnd = true }
                    .foregroundStyle(Brand.cutOff)
                    .frame(minHeight: 44)
            }
        }
        .alert(
            EndConvoyText.shared.forState(state: state, practice: !ConvoySession.shared.isLive).title,
            isPresented: Binding(get: { askEnd && !state.isEnded }, set: { askEnd = $0 })
        ) {
            let ending = EndConvoyText.shared.forState(state: state, practice: !ConvoySession.shared.isLive)
            Button(ending.confirm, role: .destructive) { ConvoySession.shared.endConvoy() }
            Button(ending.cancel, role: .cancel) {}
        }
        .onAppear {
            camera = followCamera(state)
            // Starts while a live convoy is still joining too, so sharing begins even if you leave this screen first.
            if ConvoySession.shared.wantsLocation() { location.start() }
        }
        // Sharing carries on after this screen closes, until the convoy ends (see MyLocation).
        // Ending the convoy switches location off straight away.
        .onChange(of: state.isEnded) { _, ended in
            if ended { location.stop(); nav.stop() } else if state.myCarId != nil { location.start() }
        }
        // A live convoy knows which car is yours only once it has joined, a moment after this screen opens.
        .onChange(of: state.myCarId) { _, carId in
            if carId != nil && !state.isEnded { location.start() }
        }
        // Follow the convoy as it moves or spreads out, without fighting the driver's own pinch and pan too often.
        .onChange(of: [Int(state.viewCenterMeters / 150), Int(state.viewSpanMeters / 300)]) {
            guard !nav.guidance.active else { return }
            withAnimation(.easeInOut(duration: 0.9)) { camera = followCamera(store.state) }
        }
        // While you have directions, follow your own car, facing the way you drive.
        .onReceive(nav.$guidance) { guidance in
            guard guidance.active, let me = guidance.me else { return }
            withAnimation(.easeInOut(duration: 0.9)) {
                camera = .camera(MapCamera(centerCoordinate: me, distance: 700, heading: guidance.heading ?? 0, pitch: 60))
            }
        }
        // Directions end when you leave this screen.
        .onDisappear { nav.stop() }
    }

    private func quickCall(_ text: String) {
        ConvoySession.shared.sendQuickCall(text: text)
    }

    @ViewBuilder
    private func controls(_ state: ConvoyState) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            if state.trip == nil {
                Text(myLine(state))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            if state.isEnded {
                if let trip = state.trip {
                    TripCard(trip: trip)
                    RecapShare(state: state)
                }
                Text("Your location is no longer shared with this convoy.")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                Button { router.path = [] } label: { Text("Back to meets").foregroundStyle(Brand.onGreen).frame(maxWidth: .infinity) }
                    .buttonStyle(.borderedProminent)
                    .controlSize(.large)
            } else if state.isGathering {
                HStack {
                    Button { ConvoySession.shared.setOff() } label: { Text("Set off now").foregroundStyle(Brand.onGreen).frame(maxWidth: .infinity) }
                        .buttonStyle(.borderedProminent)
                    if !nav.guidance.active {
                        Button("Directions") { nav.start(targets: state.navigationPoints) }.buttonStyle(.bordered)
                    }
                }
                .controlSize(.large)
                otherApps(waze: NavigationHandoff.waze(to: state.route.start)) {
                    openURL(NavigationHandoff.googleMapsWeb(to: state.route.start))
                }
            } else {
                // In-app turn-by-turn first (its controls are on the directions card); Waze and
                // Google Maps stay one tap away.
                if !nav.guidance.active {
                    Button { nav.start(targets: state.navigationPoints) } label: {
                        Text("Navigate to \(state.nextTargetName)").lineLimit(1).foregroundStyle(Brand.onGreen).frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.borderedProminent)
                    .controlSize(.large)
                }
                otherApps(waze: URL(string: state.wazeUrl)!) { openGoogleMaps(state.googleMapsUrl) }
                if state.isScenic {
                    Text("Scenic route: Karte and Google Maps follow it, Waze takes the fastest way.")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }

                // Quick calls: one tap, big targets, the same order as on the car screen. In the
                // narrower side panel they go two by two, so no word is shrunk or cut off.
                let grid = sideways ? [GridItem(.flexible(), spacing: 6), GridItem(.flexible(), spacing: 6)]
                    : Array(repeating: GridItem(.flexible(), spacing: 6), count: 4)
                LazyVGrid(columns: grid, spacing: 6) {
                    QuickCallButton(icon: "🔄", title: "Regroup") { ConvoySession.shared.requestRegroup() }
                    QuickCallButton(icon: "⛽", title: "Fuel") { quickCall("Need fuel") }
                    QuickCallButton(icon: "☕", title: "Stop") { quickCall("Need a stop") }
                    QuickCallButton(icon: "🅿️", title: "Pulled over") { quickCall("Pulled over") }
                }
                ReportRow(columns: sideways ? 2 : 4)
            }
            ForEach(Array(state.messages.prefix(2).enumerated()), id: \.offset) { _, message in
                Text(message).font(.caption).foregroundStyle(.secondary)
            }
        }
    }

    /// Waze and Google Maps: the other way to navigate, kept one tap away but drawn as a quiet line of
    /// links, so the quick calls (the convoy's own buttons) stand out.
    private func otherApps(waze: URL, maps: @escaping () -> Void) -> some View {
        HStack(spacing: 16) {
            Text("Or open in").foregroundStyle(.secondary)
            Button { openURL(waze) } label: { Label("Waze", systemImage: "arrow.up.right") }
            Button { maps() } label: { Label("Google Maps", systemImage: "arrow.up.right") }
        }
        .font(.subheadline)
        .labelStyle(TrailingIcon())
        .buttonStyle(.borderless)
        .frame(minHeight: 44)
    }


    private func myLine(_ state: ConvoyState) -> String {
        if state.isEnded { return "Convoy ended." }
        guard let remaining = state.myRemainingMeters?.doubleValue else {
            return "Watching only: you haven't said you're going."
        }
        if state.isGathering {
            if let mine = state.myCarId, state.checkedInIds.contains(mine) {
                return "You're checked in at \(state.meetingPointName)."
            }
            if location.status == .denied {
                return ConvoySession.shared.isLive
                    ? "Location is off, so you can't be checked in. Anyone can tap Set off now when you're all here."
                    : "Location is off, so you'll be checked in automatically in the practice convoy."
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

    /// Tilted 3D view of the whole convoy, facing the way it drives: halfway between the front and
    /// back car, pulled back to fit both, so a car cut off stays in view.
    private func followCamera(_ state: ConvoyState) -> MapCameraPosition {
        let m = state.viewCenterMeters
        let span = state.viewSpanMeters
        let at = state.route.pointAt(distance: m)
        let ahead = state.route.pointAt(distance: m + 120)
        let gathering = state.isGathering
        return .camera(MapCamera(
            centerCoordinate: coordinate(at),
            distance: gathering ? 900 : max(1400, span * 2.4),
            heading: gathering ? 0 : bearing(from: at, to: ahead),
            pitch: gathering ? 45 : (span > 900 ? 40 : 60)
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
        coordinate(state.route.pointAt(distance: store.carMeters[car.id] ?? car.metersAlongRoute))
    }

    private func coordinate(_ point: LatLng) -> CLLocationCoordinate2D {
        CLLocationCoordinate2D(latitude: point.lat, longitude: point.lng)
    }
}

private struct StatusBanner: View {
    let state: ConvoyState
    /// Under the directions card: just the headline ("1 car cut off"), so it fits and the map stays visible.
    var compact = false

    var body: some View {
        Group {
            if compact {
                Text(state.statusTitle).font(.subheadline.weight(.semibold)).lineLimit(1)
            } else {
                VStack(alignment: .leading, spacing: 2) {
                    Text(state.statusTitle).font(.title3.bold())
                    Text(state.statusDetail).font(.body)
                }
            }
        }
        .foregroundStyle(.white)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .background(background, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
        .shadow(color: .black.opacity(0.2), radius: 6, y: 3)
    }

    private var background: Color {
        if state.isEnded { return state.trip?.everyoneArrived == true ? Brand.together : Brand.ended }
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
            Button { ConvoySession.shared.requestRegroup() } label: { Text("Regroup").foregroundStyle(Brand.onGreen) }
                .buttonStyle(.borderedProminent)
        }
        .padding(12)
        .foregroundStyle(Brand.onWarning)
        .background(Brand.warningSurface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }
}

/// The next turn, big enough to read at a glance: arrow, distance, road, then time to go.
private struct DirectionsCard: View {
    let guidance: TurnByTurn.Guidance

    var body: some View {
        Group {
            if guidance.problem != nil || guidance.loading {
                // Loading or failed, the card still has a way out, and Navigate comes back once it's closed.
                HStack(spacing: 12) {
                    if let problem = guidance.problem {
                        Text(problem).font(.body)
                    } else {
                        Text("Getting directions…").font(.headline)
                    }
                    Spacer(minLength: 0)
                    cardPill(guidance.problem != nil ? "Close" : "Cancel") { TurnByTurn.shared.stop() }
                }
            } else {
                HStack(spacing: 14) {
                    Image(systemName: guidance.symbol)
                        .font(.system(size: 34, weight: .bold))
                        .foregroundStyle(Color(red: 0.36, green: 0.84, blue: 0.54))
                        .frame(width: 44)
                    VStack(alignment: .leading, spacing: 2) {
                        if !guidance.arrived && !guidance.distanceToTurn.isEmpty {
                            Text(guidance.distanceToTurn).font(.title2.bold())
                        }
                        Text(guidance.instruction).font(.headline).lineLimit(2)
                        let footer = guidance.rerouting ? TurnByTurnText.shared.FINDING_ROUTE : guidance.then.map { "Then \($0)" } ?? guidance.remaining
                        if !footer.isEmpty {
                            Text(footer).font(.subheadline).foregroundStyle(Color(white: 0.75)).lineLimit(1)
                        }
                    }
                    Spacer(minLength: 0)
                    // The directions controls live on the directions, as in other sat-navs, leaving the
                    // bottom panel for the convoy.
                    VStack(spacing: 8) {
                        cardPill(guidance.muted ? "Sound on" : "Mute") { TurnByTurn.shared.toggleMute() }
                        cardPill("Exit") { TurnByTurn.shared.stop() }
                    }
                }
            }
        }
        .foregroundStyle(.white)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .background(Color(red: 0.067, green: 0.078, blue: 0.09), in: RoundedRectangle(cornerRadius: 20, style: .continuous))
        .shadow(color: .black.opacity(0.25), radius: 6, y: 3)
    }
}

/// A small button on the dark directions card.
private func cardPill(_ title: String, action: @escaping () -> Void) -> some View {
    Button(action: action) {
        Text(title)
            .font(.subheadline.weight(.semibold))
            .lineLimit(1)
            .frame(minWidth: 72, minHeight: 44)
            .padding(.horizontal, 4)
            .background(.white.opacity(0.14), in: Capsule())
    }
    .buttonStyle(.plain)
    .foregroundStyle(.white)
}

/// "Waze ↗": the text first, then a small arrow saying it leaves the app.
struct TrailingIcon: LabelStyle {
    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 3) {
            configuration.title
            configuration.icon.imageScale(.small)
        }
    }
}

/// A quick call: an icon you can find without reading, and its word. After a tap it turns green
/// and says "Sent" for two seconds, with a tap you can feel, so a driver needn't look twice.
private struct QuickCallButton: View {
    let icon: String
    let title: String
    let action: () -> Void
    @State private var sent = false

    var body: some View {
        Button {
            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
            action()
            withAnimation(.easeOut(duration: 0.15)) { sent = true }
            DispatchQueue.main.asyncAfter(deadline: .now() + 2) {
                withAnimation(.easeOut(duration: 0.3)) { sent = false }
            }
        } label: {
            VStack(spacing: 2) {
                Text(sent ? "✓" : icon).font(.title3)
                Text(sent ? "Sent" : title)
                    .font(.subheadline.weight(.semibold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
            }
            .frame(maxWidth: .infinity, minHeight: 52)
        }
        .buttonStyle(.bordered)
        .tint(sent ? Brand.together : nil)
        .accessibilityLabel(sent ? "\(title), sent" : title)
    }
}

/// How the drive went: the last thing drivers see, so it should feel like an arrival, not a switch-off.
private struct TripCard: View {
    let trip: TripSummary

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(trip.everyoneArrived ? "🏁  \(trip.headline)" : trip.headline)
                .font(.headline)
            HStack(spacing: 8) {
                stat(trip.distanceValue, "driven")
                stat(trip.durationValue, "on the road")
                stat(trip.carsValue, trip.cars == 1 ? "car" : "cars")
            }
            Text(trip.regroupLine)
                .font(.subheadline)
                .foregroundStyle(.secondary)
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color(.systemBackground), in: RoundedRectangle(cornerRadius: 20, style: .continuous))
    }

    private func stat(_ value: String, _ label: String) -> some View {
        VStack(spacing: 2) {
            Text(value).font(.title3.bold()).lineLimit(1).minimumScaleFactor(0.7)
            Text(label).font(.caption).foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 12)
        .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .accessibilityElement(children: .combine)
    }
}

/**
 * Police, a hazard, an accident or roadworks, for the cars behind: one "Report" button that opens
 * the four choices, so the drive screen doesn't grow a second row of big buttons. The choices close
 * again a moment after one is sent.
 */
private struct ReportRow: View {
    let columns: Int
    @State private var open = false

    private let kinds = [ReportKind.police, ReportKind.hazard, ReportKind.accident, ReportKind.roadworks]

    var body: some View {
        if open {
            VStack(alignment: .trailing, spacing: 6) {
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: columns), spacing: 6) {
                    ForEach(kinds, id: \.name) { kind in
                        QuickCallButton(icon: kind.emoji, title: kind.label) {
                            ConvoySession.shared.report(kind: kind)
                            DispatchQueue.main.asyncAfter(deadline: .now() + 2.2) {
                                withAnimation { open = false }
                            }
                        }
                    }
                }
                Button("Close") { withAnimation { open = false } }
                    .buttonStyle(.borderless)
                    .frame(minHeight: 44)
            }
        } else {
            Button { withAnimation { open = true } } label: {
                Text("🚨  Report police or a hazard")
                    .font(.subheadline.weight(.semibold))
                    .frame(maxWidth: .infinity, minHeight: 36)
            }
            .buttonStyle(.bordered)
        }
    }
}

/** The next report ahead of you, with a tap you can feel when a new one appears. */
private struct ReportNote: View {
    let ahead: ReportAhead

    var body: some View {
        Text(ahead.text)
            .font(.body.weight(.semibold))
            .foregroundStyle(Color(red: 0x3A / 255, green: 0x2A / 255, blue: 0))
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 16).padding(.vertical, 12)
            .background(Color(red: 1, green: 0xE0 / 255, blue: 0x8A / 255), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .onAppear { UINotificationFeedbackGenerator().notificationOccurred(.warning) }
            .onChange(of: ahead.report) { UINotificationFeedbackGenerator().notificationOccurred(.warning) }
            .accessibilityAddTraits(.updatesFrequently)
    }
}

/// The measured height of the convoy's bottom controls, so their panel can hug them.
private struct PanelHeight: PreferenceKey {
    static var defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = max(value, nextValue()) }
}
