import Shared
import SwiftUI

/// The convoy screen: gathering head count, map, split banner, quick calls,
/// the Waze / Google Maps hand-off, and End convoy (which switches location off).
struct ConvoyView: View {
    @ObservedObject private var store = ConvoyStore.shared
    @ObservedObject private var location = MyLocation.shared
    @ObservedObject private var nav = TurnByTurn.shared
    @Environment(\.openURL) private var openURL
    @EnvironmentObject private var router: Router
    @State private var panelHeight: CGFloat = 220
    /// The End / Leave question is showing.
    @State private var askEnd = false
    /// The panel shows everything instead of only what a driver needs at a glance.
    @State private var expanded = false
    /// The four report choices are showing.
    @State private var reporting = false
    @Environment(\.verticalSizeClass) private var verticalSize

    /// Sideways the screen is short, so the controls move to a side panel and the map keeps its height.
    private var sideways: Bool { verticalSize == .compact }
    private static let sidePanelWidth: CGFloat = 330

    var body: some View {
        let state = store.state
        // Sat-nav layout: the 3D map fills the screen, the convoy's status floats on top and the
        // controls sit in a panel at the bottom. Both are safe-area insets, so the map keeps the
        // convoy centred in the part you can see.
        GeometryReader { geo in
            // The map runs under the panels; it keeps the convoy in the part you can see.
            let inset = geo.safeAreaInsets
            // The side panel's width doesn't always arrive in the safe area; without it the cars sit under its edge.
            let left = sideways && inset.leading < Self.sidePanelWidth ? inset.leading + Self.sidePanelWidth : inset.leading
            ConvoyMap(
                state: state,
                guidance: nav.guidance,
                padding: UIEdgeInsets(top: inset.top, left: left, bottom: inset.bottom, right: inset.trailing)
            )
        }
        .ignoresSafeArea()
        .safeAreaInset(edge: .top) {
            VStack(spacing: 8) {
                if nav.guidance.active {
                    DirectionsCard(guidance: nav.guidance)
                }
                StatusBanner(state: state, compact: nav.guidance.active)
                DriveNotesView(state: state)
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
                        UnevenRoundedRectangle(topLeadingRadius: 20, topTrailingRadius: 20, style: .continuous)
                            .fill(Brand.surface)
                            .stroke(Brand.hairline, lineWidth: 1)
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
                .frame(width: Self.sidePanelWidth)
                .background {
                    UnevenRoundedRectangle(bottomTrailingRadius: 20, topTrailingRadius: 20, style: .continuous)
                        .fill(Brand.surface)
                        .stroke(Brand.hairline, lineWidth: 1)
                        .ignoresSafeArea(edges: .vertical)
                }
            }
        }
        // The strip behind the title bar, over the map. Not .toolbarBackground: that rebuilds the bar without
        // Karte's title font, here and on every screen opened afterwards.
        .overlay(alignment: .top) {
            Rectangle().fill(Brand.hairline).frame(height: 0.5).background(.bar)
        }
        .navigationTitle(state.title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if !state.isEnded {
                // Never one tap: the organiser ends it for everyone, anyone else leaves. Both ask first.
                Button(EndConvoyText.shared.forState(state: state, practice: !ConvoySession.shared.isLive).button, role: .destructive) { askEnd = true }
                    .foregroundStyle(Brand.redText)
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
        .overlay {
            // The screenshot run's look at the CarPlay map (see CarScreenPreview).
            if CarScreenPreview.on { CarScreenPreview(state: state) }
        }
        .onAppear {
            // Starts while a live convoy is still joining too, so sharing begins even if you leave this screen first.
            if ConvoySession.shared.wantsLocation() { location.start() }
            nav.shown(on: .phone)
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
        // Directions end when you leave this screen, unless they're on the car's too.
        .onDisappear { nav.gone(from: .phone) }
    }

    private func quickCall(_ text: String) {
        ConvoySession.shared.sendQuickCall(text: text)
    }

    @ViewBuilder
    private func controls(_ state: ConvoyState) -> some View {
        let driving = !state.isEnded && !state.isGathering
        // On the road only what a driver needs at a glance; the rest is one tap away. Sideways there is room for all of it.
        let showAll = !driving || sideways || expanded
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                if state.trip == nil { myLine(state, large: driving) }
                Spacer(minLength: 0)
                if driving && !sideways {
                    Button { withAnimation { expanded.toggle() } } label: {
                        Label(expanded ? "Less" : "More", systemImage: expanded ? "chevron.down" : "chevron.up")
                            .font(.subheadline.weight(.semibold))
                            .frame(minHeight: 44)
                    }
                    .labelStyle(TrailingIcon())
                    .buttonStyle(.borderless)
                }
            }
            if state.isEnded {
                if let trip = state.trip {
                    TripCard(trip: trip)
                    RecapShare(state: state)
                }
                Button { router.path = [] } label: { Text("Back to meets").frame(maxWidth: .infinity, minHeight: 34) }
                    .buttonStyle(MainButtonStyle())
            } else if state.isGathering {
                HStack {
                    Button { ConvoySession.shared.setOff() } label: { Text("Set off now").frame(maxWidth: .infinity, minHeight: 34) }
                        .buttonStyle(MainButtonStyle())
                    if !nav.guidance.active {
                        Button { nav.start(targets: state.navigationPoints) } label: { Text("Directions").frame(minHeight: 34) }
                            .buttonStyle(LineButtonStyle())
                    }
                }
                if let label = GatherCall.shared.label(state: state) {
                    QuickCallButton(icon: GatherCall.shared.ICON, title: label) { GatherCall.shared.send() }
                }
                otherApps(waze: NavigationHandoff.waze(to: state.route.start)) {
                    openURL(NavigationHandoff.googleMapsWeb(to: state.route.start))
                }
            } else {
                // In-app turn-by-turn first (its controls are on the directions card), with Report beside
                // it; the four report choices take the row's place while they're open.
                if reporting {
                    ReportChoices(columns: sideways ? 2 : 4) { withAnimation { reporting = false } }
                } else {
                    HStack(spacing: 8) {
                        if !nav.guidance.active {
                            Button { nav.start(targets: state.navigationPoints) } label: {
                                Text("Navigate to \(state.nextTargetName)").lineLimit(2).minimumScaleFactor(0.8)
                                    .multilineTextAlignment(.center)
                                    .frame(maxWidth: .infinity, minHeight: 34)
                            }
                            .buttonStyle(MainButtonStyle())
                        }
                        Button { withAnimation { reporting = true } } label: {
                            Label("Report", systemImage: KarteIcon.hazard.symbol).lineLimit(1).fixedSize()
                                .frame(maxWidth: nav.guidance.active ? .infinity : nil, minHeight: 34)
                        }
                        .buttonStyle(LineButtonStyle())
                        .accessibilityLabel("Report police or a hazard")
                    }
                }

                // Quick calls: one tap, big targets, the same order as on the car screen. In the
                // narrower side panel they go two to a row, so no word is shrunk or cut off.
                let grid = sideways ? [GridItem(.flexible(), spacing: 8), GridItem(.flexible(), spacing: 8)]
                    : Array(repeating: GridItem(.flexible(), spacing: 8), count: 3)
                LazyVGrid(columns: grid, spacing: 8) {
                    QuickCallButton(icon: .fuel, title: "Fuel") { quickCall("Need fuel") }
                    QuickCallButton(icon: .rest, title: "Break") { quickCall("Need a break") }
                    QuickCallButton(icon: .pulledOver, title: "Pulled over") { quickCall("Pulled over") }
                }
                if showAll {
                    otherApps(waze: URL(string: state.wazeUrl)!) { openGoogleMaps(state.googleMapsUrl) }
                    if state.isScenic {
                        Text("Scenic route: Karte and Google Maps follow it, Waze takes the fastest way.")
                            .font(.caption)
                            .foregroundStyle(Brand.quietText)
                    }
                    if state.myCarId != nil { SpokenWarningsSwitch() }
                }
            }
            if showAll {
                ForEach(Array(state.messages.prefix(driving ? 5 : 2).enumerated()), id: \.offset) { _, message in
                    Text(message).font(.subheadline).foregroundStyle(Brand.quietText)
                }
            }
        }
    }

    /// Waze and Google Maps: the other way to navigate, kept one tap away but drawn as a quiet line of
    /// links, so the quick calls (the convoy's own buttons) stand out.
    private func otherApps(waze: URL, maps: @escaping () -> Void) -> some View {
        HStack(spacing: 16) {
            Text("Or open in").foregroundStyle(Brand.quietText)
            Button { openURL(waze) } label: { Label("Waze", systemImage: "arrow.up.right") }
            Button { maps() } label: { Label("Google Maps", systemImage: "arrow.up.right") }
        }
        .font(.subheadline)
        .labelStyle(TrailingIcon())
        .buttonStyle(.borderless)
        .frame(minHeight: 44)
    }


    /// Where you stand: how far to go (large on the road, to read at a glance), and anything wrong with your location.
    @ViewBuilder
    private func myLine(_ state: ConvoyState, large: Bool) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            if large, let remaining = state.myRemainingMeters?.doubleValue {
                Text("\(ConvoyKt.formatDistance(meters: remaining)) to \(state.destinationName)")
                    .font(.headline).monospacedDigit()
                    .lineLimit(1)
            }
            // Where you could stop next, should someone need to.
            if !state.nextRoadStops.isEmpty {
                HStack(spacing: 14) {
                    ForEach(Array(state.nextRoadStops.enumerated()), id: \.offset) { _, next in
                        HStack(spacing: 5) {
                            Image(systemName: next.stop.kind.icon.symbol).imageScale(.small).foregroundStyle(Brand.quietText)
                            Text(next.text)
                        }
                        .accessibilityElement(children: .ignore)
                        .accessibilityLabel(next.words)
                    }
                }
                .font(.subheadline).lineLimit(1)
            }
            if let note = WhereYouStand.shared.note(
                state: state, denied: location.status == .denied, waiting: location.status == .waiting,
                live: ConvoySession.shared.isLive
            ) {
                Text(note).font(.subheadline).foregroundStyle(Brand.quietText)
            }
        }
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


}

private struct StatusBanner: View {
    let state: ConvoyState
    /// Under the directions card: one line, so it fits and the map stays visible. Together (green) it
    /// says who is around you; split (red), what's wrong ("1 car cut off").
    var compact = false

    var body: some View {
        // Only trouble fills the panel. When all is well a dot in the convoy's colour is enough, so red stands out.
        HStack(spacing: 12) {
            if let dot {
                Circle().fill(dot).frame(width: 12, height: 12)
                    .padding(5).background(dot.opacity(0.2), in: Circle())
            }
            if compact {
                Text(state.isTogether ? state.orderLine ?? state.statusTitle : state.statusTitle)
                    .font(.subheadline.weight(.semibold)).lineLimit(1)
            } else {
                VStack(alignment: .leading, spacing: 2) {
                    Text(state.statusTitle).font(.title3.bold()).monospacedDigit()
                    Text(state.statusDetail).font(.body).foregroundStyle(dot == nil ? .white : Brand.quietText)
                }
            }
        }
        .foregroundStyle(dot == nil ? .white : Brand.ink)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .panel(dot == nil ? Brand.cutOff : Brand.surface, line: dot == nil ? nil : Brand.hairline)
        .shadow(color: .black.opacity(0.12), radius: 5, y: 2)
    }

    /// nil when someone is cut off.
    private var dot: Color? {
        if state.isEnded { return state.trip?.everyoneArrived == true ? Brand.together : Brand.ended }
        if state.isGathering { return Brand.gathering }
        return state.isTogether ? Brand.together : nil
    }
}

/// What to tell the driver: only the most urgent note (driveNotes in shared), so the map stays visible,
/// with a count of the others that opens them for a while. A buzz says something new came up, three for
/// a sudden stop: hard to miss with the phone in a mount.
private struct DriveNotesView: View {
    let state: ConvoyState
    @State private var announcer = NoteAnnouncer()
    @State private var showAll = false

    var body: some View {
        let notes = state.driveNotes
        VStack(spacing: 8) {
            ForEach(Array((showAll ? notes : Array(notes.prefix(1))).enumerated()), id: \.element.key) { index, note in
                NoteCard(note: note, more: index == 0 && !showAll ? notes.count - 1 : 0) { withAnimation { showAll = true } }
            }
        }
        .onReceive(ConvoyStore.shared.$state) { buzzForNew($0) }
        .task(id: showAll) {
            guard showAll else { return }
            try? await Task.sleep(for: .seconds(8))
            withAnimation { showAll = false }
        }
    }

    private func buzzForNew(_ state: ConvoyState) {
        let now = Int64(ProcessInfo.processInfo.systemUptime * 1000)
        let fresh = announcer.fresh(state: state, now: now).filter { $0.kind != .offline }
        guard !fresh.isEmpty else { return }
        let urgent = fresh.contains { $0.urgent }
        for i in 0..<(urgent ? 3 : 1) {
            DispatchQueue.main.asyncAfter(deadline: .now() + Double(i) * 0.35) {
                UINotificationFeedbackGenerator().notificationOccurred(urgent ? .error : .warning)
            }
        }
    }
}

private struct NoteCard: View {
    let note: DriveNote
    /// How many other notes are waiting behind this one.
    let more: Int
    let onMore: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            if let icon = note.icon {
                Image(systemName: icon.symbol).font(.system(size: 20, weight: .semibold)).accessibilityHidden(true)
            }
            Text(note.text)
                .font(.body.weight(.semibold))
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.vertical, 12)
            if more > 0 {
                Button(action: onMore) {
                    Text("+\(more) more").font(.subheadline.weight(.semibold)).frame(minWidth: 60, minHeight: 44)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(more == 1 ? "Show 1 more warning" : "Show \(more) more warnings")
            }
        }
        .padding(.leading, 16)
        .padding(.trailing, 10)
        .foregroundStyle(ink)
        .panel(fill, line: note.kind == .call ? Brand.hairline : nil)
        .shadow(color: .black.opacity(0.12), radius: 5, y: 2)
    }

    private var fill: Color {
        switch note.kind {
        case .suddenStop: return Brand.cutOff
        case .offline: return Brand.ended
        case .call: return Brand.surface
        default: return Brand.warningSurface
        }
    }

    private var ink: Color {
        switch note.kind {
        case .suddenStop, .offline: return .white
        case .call: return Brand.ink
        default: return Brand.onWarning
        }
    }
}

/// "Spoken warnings": on for every driver until they switch it off here.
private struct SpokenWarningsSwitch: View {
    @State private var on = SpokenWarnings.shared.isOn()

    var body: some View {
        Toggle(isOn: $on) {
            VStack(alignment: .leading, spacing: 1) {
                Text("Spoken warnings")
                Text("Sudden stops, slow cars, reports and calls, read aloud")
                    .font(.caption)
                    .foregroundStyle(Brand.quietText)
            }
        }
        .tint(Brand.toggle)
        .frame(minHeight: 48)
        .onChange(of: on) { _, now in WarningVoice.shared.setOn(now) }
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
                        .foregroundStyle(Brand.directions)
                        .frame(width: 44)
                    VStack(alignment: .leading, spacing: 2) {
                        if !guidance.arrived && !guidance.distanceToTurn.isEmpty {
                            Text(guidance.distanceToTurn).font(.title2.bold()).monospacedDigit()
                        }
                        Text(guidance.instruction).font(.headline).lineLimit(2)
                        let footer = guidance.rerouting ? TurnByTurnText.shared.FINDING_ROUTE : guidance.then.map { "Then \($0)" } ?? guidance.remaining
                        if !footer.isEmpty {
                            Text(footer).font(.subheadline).foregroundStyle(Brand.nightQuiet).lineLimit(1)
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
        .foregroundStyle(Brand.ivory)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .panel(Brand.night, line: Brand.nightLine)
        .shadow(color: .black.opacity(0.16), radius: 5, y: 2)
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
            .background(.white.opacity(0.1), in: Brand.control)
    }
    .buttonStyle(.plain)
    .foregroundStyle(Brand.ivory)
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
    let icon: KarteIcon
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
            VStack(spacing: 4) {
                Image(systemName: sent ? "checkmark" : icon.symbol)
                    .font(.system(size: 19, weight: .semibold))
                    .frame(height: 24)
                Text(sent ? "Sent" : title)
                    .font(.subheadline.weight(.semibold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
            }
            .frame(maxWidth: .infinity, minHeight: 50)
            .padding(.horizontal, -12) // four in a row: "Roadworks" needs nearly the whole width
        }
        .buttonStyle(MainButtonStyle(fill: sent ? Brand.together : Brand.quiet, ink: sent ? .white : Brand.ink))
        .accessibilityLabel(sent ? "\(title), sent" : title)
    }
}

/// How the drive went: the last thing drivers see, so it should feel like an arrival, not a switch-off.
private struct TripCard: View {
    let trip: TripSummary

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 10) {
                if trip.everyoneArrived {
                    Image(systemName: KarteIcon.flag.symbol).font(.title3).foregroundStyle(Brand.togetherText).accessibilityHidden(true)
                }
                Text(trip.headline).font(Brand.title(20, .title3))
            }
            HStack(spacing: 8) {
                stat(trip.distanceValue, "driven")
                stat(trip.durationValue, "on the road")
                stat(trip.carsValue, trip.cars == 1 ? "car" : "cars")
            }
            Text(trip.splitLine)
                .font(.subheadline)
                .foregroundStyle(Brand.quietText)
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .panel()
    }

    private func stat(_ value: String, _ label: String) -> some View {
        VStack(spacing: 2) {
            Text(value).font(Brand.title(20, .title3)).lineLimit(1).minimumScaleFactor(0.7)
            Text(label).font(.caption).foregroundStyle(Brand.quietText)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 12)
        .background(Brand.quiet, in: Brand.control)
        .accessibilityElement(children: .combine)
    }
}

/// Police, a hazard, an accident or roadworks, for the cars behind: the four choices the Report
/// button opens. They close again a moment after one is sent.
private struct ReportChoices: View {
    let columns: Int
    let onClose: () -> Void
    @Environment(\.dynamicTypeSize) private var textSize

    private let kinds = [ReportKind.police, ReportKind.hazard, ReportKind.accident, ReportKind.roadworks]

    var body: some View {
        VStack(alignment: .trailing, spacing: 8) {
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: textSize >= .xxLarge ? 2 : columns), spacing: 8) {
                ForEach(kinds, id: \.name) { kind in
                    QuickCallButton(icon: kind.icon, title: kind.label) {
                        ConvoySession.shared.report(kind: kind)
                        DispatchQueue.main.asyncAfter(deadline: .now() + 2.2) { onClose() }
                    }
                }
            }
            Button("Close", action: onClose)
                .buttonStyle(.borderless)
                .frame(minHeight: 44)
        }
    }
}

/// The measured height of the convoy's bottom controls, so their panel can hug them.
private struct PanelHeight: PreferenceKey {
    static var defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = max(value, nextValue()) }
}
