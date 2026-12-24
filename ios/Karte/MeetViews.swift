import Shared
import SwiftUI

private func whenText(_ meet: Meet) -> String {
    let date = Date(timeIntervalSince1970: TimeInterval(meet.startsAtEpochMs) / 1000)
    return date.formatted(date: .abbreviated, time: .shortened)
}

private var me: String { MeetStore.shared.myName() }

struct MeetListView: View {
    @ObservedObject private var store = MeetsObserver.shared
    @ObservedObject private var convoy = ConvoyStore.shared
    @State private var editingProfile = false
    @State private var interruptedGone = false
    // For the iPhone screenshot run, which has no backend: shows the welcome screen once.
    @State private var welcomePreview = ProcessInfo.processInfo.environment["KARTE_SHOW_WELCOME"] == "1"

    var body: some View {
        if store.account.needsProfile || welcomePreview {
            WelcomeView { welcomePreview = false }
        } else {
            list
        }
    }

    private var list: some View {
        List {
            Group {
                Section {
                    AccountRow(account: store.account) { editingProfile = true }
                }
                // The way back to a convoy that is still running (and sharing your location).
                if convoy.state.isEnded == false && ConvoySession.shared.isAnyRunning() {
                    Section {
                        NavigationLink(value: Screen.convoy) {
                            RunningConvoyRow(title: convoy.state.title, detail: convoy.state.statusTitle)
                        }
                    }
                }
                // A live convoy that was still sharing when Karte was closed (by you, or by iOS): the way back to its meet.
                if !interruptedGone, let id = ConvoySession.shared.interruptedMeetId(),
                   let meet = store.meets.first(where: { $0.id == id }) {
                    Section {
                        NavigationLink(value: Screen.meet(meet.id)) {
                            VStack(alignment: .leading, spacing: 4) {
                                Text("Sharing stopped").font(Brand.title(17))
                                Text("Karte was closed during \"\(meet.title)\". Open it and tap Start convoy to rejoin.")
                                    .font(.subheadline)
                            }
                            .padding(.vertical, 4)
                        }
                        Button("Dismiss") {
                            ConvoySession.shared.dismissInterrupted()
                            interruptedGone = true
                        }
                    }
                }
                // Meets are invite-link only, so a new driver has only the practice meets: say how others arrive.
                if store.account.online && !store.meets.contains(where: { !$0.demo }) {
                    Section {
                        VStack(alignment: .leading, spacing: 6) {
                            Text(MeetLinks.shared.EMPTY_TITLE).font(Brand.title(17))
                            Text(MeetLinks.shared.EMPTY_TEXT)
                                .font(.subheadline)
                                .foregroundStyle(Brand.quietText)
                        }
                        .padding(.vertical, 4)
                    }
                }
                // Each meet its own card, as on Android.
                ForEach(store.meets, id: \.id) { meet in
                    Section { NavigationLink(value: Screen.meet(meet.id)) { MeetRow(meet: meet) } }
                }
                // Organisers look back at who came: shown only to organisers, and only while online (it needs the backend).
                if MeetStore.shared.showsPastDrives(account: store.account, meets: store.meets) {
                    Section {
                        NavigationLink(value: Screen.pastDrives) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("Past drives").font(Brand.title(17))
                                Text("Who came on meets you organised").font(.subheadline).foregroundStyle(Brand.quietText)
                            }
                            .padding(.vertical, 4)
                        }
                    }
                }
            }
            .listRowBackground(Brand.surface)
        }
        .onPaper()
        .listSectionSpacing(16)
        .refreshable { MeetStore.shared.refresh() }
        .navigationTitle("Upcoming meets")
        .toolbar {
            NavigationLink(value: Screen.createMeet) {
                Label("New meet", systemImage: "plus")
            }
        }
        .sheet(isPresented: Binding(
            get: { editingProfile },
            set: { if !$0 { editingProfile = false } }
        )) {
            ProfileSheet(account: store.account) { editingProfile = false }
        }
    }
}

/// "Convoy running", at the top of the meet list while you're in one.
private struct RunningConvoyRow: View {
    let title: String
    let detail: String

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: "location.fill")
                .foregroundStyle(.white)
                .frame(width: 36, height: 36)
                .background(Brand.together, in: Circle())
            VStack(alignment: .leading, spacing: 2) {
                Text("Convoy running").font(Brand.title(17))
                Text("\(title) · \(detail)").font(.subheadline).foregroundStyle(Brand.quietText).lineLimit(1)
            }
            Spacer()
            Text("Open").font(.subheadline.weight(.semibold)).foregroundStyle(Brand.accent)
        }
        .padding(.vertical, 4)
        .accessibilityElement(children: .combine)
    }
}

/// Who you are to other drivers, and whether the app is online.
private struct AccountRow: View {
    let account: Account
    let onEdit: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            Initials(name: account.me.name, size: 40)
                .overlay(alignment: .bottomTrailing) {
                    // Online dot: green when meets are shared, grey while connecting or offline.
                    Circle()
                        .fill(account.online ? Brand.together : Brand.ended)
                        .frame(width: 12, height: 12)
                        .overlay(Circle().stroke(Brand.surface, lineWidth: 2))
                }
            VStack(alignment: .leading, spacing: 2) {
                Text(account.me.name).font(.subheadline.weight(.semibold))
                Text(account.me.car.isEmpty ? "no car set" : account.me.car)
                    .font(.caption).foregroundStyle(Brand.quietText)
                if let status {
                    Text(status).font(.caption).foregroundStyle(account.notice == nil ? Brand.quietText : Brand.redText)
                }
            }
            Spacer()
            Button("Change", action: onEdit).buttonStyle(.borderless)
            if account.notice != nil && !account.online {
                Button("Retry") { MeetStore.shared.connect() }.buttonStyle(.borderless)
            }
        }
    }

    /// Words only when something needs saying: the green dot already says "online".
    private var status: String? {
        if let notice = account.notice { return notice }
        if account.online { return nil }
        if account.needsProfile { return "Add your name to see and share meets" }
        return "Connecting…"
    }
}

/// Asks for the name and car other drivers will see.
private struct ProfileSheet: View {
    let account: Account
    let onDone: () -> Void
    @State private var name = ""
    @State private var car = ""
    @State private var pickedBody: CarBody?
    @State private var pickedPaint: CarPaint?
    @State private var confirmingDelete = false

    var body: some View {
        NavigationStack {
            Form {
                Group {
                    Section(footer: Text("Other drivers in your meets see these.")) {
                        TextField("Name", text: $name)
                        TextField("Car (optional)", text: $car)
                    }
                    CarLookSection(car: car, pickedBody: $pickedBody, pickedPaint: $pickedPaint)
                    KeepAccountSection(account: account, onSwitched: onDone)
                    if account.online && !account.needsProfile {
                        Section {
                            Button("Delete my data", role: .destructive) { confirmingDelete = true }
                        }
                    }
                }
                .listRowBackground(Brand.surface)
            }
            .onPaper()
            .confirmationDialog("Delete your data?", isPresented: $confirmingDelete, titleVisibility: .visible) {
                Button("Delete", role: .destructive) {
                    MeetStore.shared.deleteMyData { _ in }
                    onDone()
                }
                Button("Keep it", role: .cancel) {}
            } message: {
                Text("This deletes your name and car, your answers, and the meets you organise (for everyone going). It can't be undone.")
            }
            .navigationTitle("Your name and car")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        MeetStore.shared.saveProfile(name: String(name.prefix(40)), car: String(car.prefix(60)))
                        MyCarLook.shared.save(body: pickedBody, paint: pickedPaint)
                        onDone()
                    }
                    .disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)
                }
                if !account.needsProfile {
                    ToolbarItem(placement: .cancellationAction) { Button("Cancel", action: onDone) }
                }
            }
            .onAppear {
                if !account.needsProfile {
                    name = account.me.name
                    car = account.me.car
                }
                pickedBody = MyCarLook.shared.pickedBody()
                pickedPaint = MyCarLook.shared.pickedPaint()
            }
        }
    }
}

struct MeetDetailView: View {
    let meetId: String
    @ObservedObject private var store = MeetsObserver.shared
    @ObservedObject private var convoy = ConvoyStore.shared
    @EnvironmentObject private var router: Router
    @Environment(\.openURL) private var openURL
    @State private var fullAlert = false
    @State private var confirmingCancel = false
    @State private var editing = false
    @State private var addingToCalendar = false
    @State private var showingQR = false

    var body: some View {
        Group {
            if let meet = store.meets.first(where: { $0.id == meetId }) {
                content(meet)
            } else {
                // An invite link being checked or found wrong, a meet still loading, or one that was cancelled.
                // Re-read whenever the store publishes (linkChecks changes when a link's check ends).
                let _ = store.linkChecks
                VStack(spacing: 12) {
                    Text(MeetStore.shared.missingMeetText(meetId: meetId))
                        .multilineTextAlignment(.center)
                    if MeetStore.shared.canRetryMissing(meetId: meetId) { Button("Try again") { MeetStore.shared.retryMissing(meetId: meetId) } }
                }
                .padding(24)
            }
        }
        // Fresh answers each time the page opens (others may have replied since).
        .onAppear {
            MeetStore.shared.refresh()
            // The organiser's invite link too, in case a new one was made on another phone.
            MeetStore.shared.refreshLinkToken(meetId: meetId)
        }
    }

    private func content(_ meet: Meet) -> some View {
        let mine = MeetStore.shared.myRsvp(meet: meet)?.status
        return List {
            Group {
                Section {
                    HStack(spacing: 14) {
                        DateTile(meet: meet)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(meet.title).font(Brand.title(21, .title3))
                            Text("\(Date(timeIntervalSince1970: TimeInterval(meet.startsAtEpochMs) / 1000).formatted(date: .omitted, time: .shortened)) · organised by \(meet.organiser)")
                                .font(.subheadline).foregroundStyle(Brand.quietText)
                        }
                    }
                    if MeetStore.shared.invitedLabel(meet: meet) != nil { InvitedPill(meet: meet) }
                    if !meet.notes.isEmpty { Text(meet.notes).foregroundStyle(Brand.quietText) }
                    if meet.demo {
                        // The amber pill, as on Android: amber means "watch out", here that it isn't real.
                        Pill(text: "Practice meet: only on this phone, and its convoy is simulated", fill: Brand.warningSurface, ink: Brand.onWarning)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    if meet.savedCopy {
                        Pill(text: MeetLinks.shared.SAVED_COPY, fill: Brand.warningSurface, ink: Brand.onWarning)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                // Your answer comes first: it's the one thing most people open the page to do.
                Section("Are you coming?") {
                    HStack {
                        answerButton(MeetStore.shared.canIGo(meet: meet) ? "Going" : "Full", .going, mine, meet)
                            .disabled(!MeetStore.shared.canIGo(meet: meet))
                        answerButton("Maybe", .maybe, mine, meet)
                        answerButton("Can't", .notGoing, mine, meet)
                    }
                    .disabled(meet.savedCopy)
                    Button("Add to calendar") { addingToCalendar = true }
                }
                Section("Route · \(meet.routeSummary)") {
                    RoutePreview(meet: meet, height: 170)
                        .listRowInsets(EdgeInsets())
                    RouteTimeline(start: meet.meetingPoint.name, stops: meet.stops.map(\.name), finish: meet.destination.name)
                        .padding(.vertical, 4)
                    OfflineMapRow(meet: meet)
                    // The same quiet link line as on the convoy screen, so it doesn't compete with the answers.
                    HStack(spacing: 16) {
                        Text("To the start:").foregroundStyle(Brand.quietText)
                        Button { openURL(NavigationHandoff.waze(to: meet.meetingPoint.location)) } label: {
                            Label("Waze", systemImage: "arrow.up.right")
                        }
                        Button { openGoogleMaps(meet.meetingPoint.location) } label: {
                            Label("Google Maps", systemImage: "arrow.up.right")
                        }
                    }
                    .font(.subheadline)
                    .labelStyle(TrailingIcon())
                    .buttonStyle(.borderless)
                    .frame(minHeight: 44)
                }
                Section("\(meet.going.count) of \(meet.maxCars) cars going") {
                    ProgressView(value: Double(meet.going.count), total: Double(max(meet.maxCars, 1)))
                    ForEach(Array(meet.going.enumerated()), id: \.offset) { _, r in
                        HStack(spacing: 12) {
                            Initials(name: r.driver)
                            VStack(alignment: .leading, spacing: 1) {
                                Text(r.driver == meet.organiser ? "\(r.driver) · organiser" : r.driver).font(.subheadline.weight(.semibold))
                                if !r.car.isEmpty { Text(r.car).font(.caption).foregroundStyle(Brand.quietText) }
                            }
                        }
                    }
                    if !meet.maybe.isEmpty {
                        Text("Maybe: " + meet.maybe.map(\.driver).joined(separator: ", "))
                            .font(.caption).foregroundStyle(Brand.quietText)
                    }
                }
                Section {
                    // The QR code is the invite link, so only the organiser gets it, as with Invite.
                    if (meet.demo || MeetStore.shared.isMine(meet: meet)) && meet.canShareInvite {
                        Button("Show QR code") {
                            MeetStore.shared.refreshLinkToken(meetId: meet.id)
                            showingQR = true
                        }
                    }
                    // Beside the QR code: the organiser can swap a link that was shared too widely.
                    NewInviteLinkRow(meet: meet)
                } footer: {
                    Text("Your location is shared with this convoy only from Start convoy until you end or leave the convoy. Nothing is shared between meets.")
                }
                if MeetStore.shared.isMine(meet: meet) && !meet.savedCopy {
                    Section {
                        InvitePastDriversRow(meet: meet)
                        Button("Edit time, cars or notes") { editing = true }
                        Button("Cancel this meet", role: .destructive) { confirmingCancel = true }
                    }
                }
            }
            .listRowBackground(Brand.surface)
        }
        .onPaper()
        // The main action stays in reach of your thumb, as on Android, instead of below the fold.
        .safeAreaInset(edge: .bottom) {
            HStack(spacing: 12) {
                // Already running: go back to it instead of starting it again (which would reset the trip).
                let running = ConvoySession.shared.isRunning(meetId: meet.id) && !convoy.state.isEnded
                Button {
                    if !running { ConvoySession.shared.startConvoy(meet: meet) }
                    router.path.append(.convoy)
                } label: {
                    Text(running ? "Back to convoy" : "Start convoy").frame(maxWidth: .infinity, minHeight: 34)
                }
                .buttonStyle(MainButtonStyle())
                // A shared meet's convoy is for drivers who are going; practice meets can be watched.
                .disabled(!meet.demo && (mine != .going || meet.savedCopy))
                // Meets are invite-link only and only the organiser has the link; it waits for the link to load.
                if meet.demo || MeetStore.shared.isMine(meet: meet) {
                    ShareLink(item: "Join \"\(meet.title)\" on Karte: \(meet.inviteLink)") {
                        Text("Invite").frame(minHeight: 34)
                    }
                    .buttonStyle(LineButtonStyle())
                    .disabled(!meet.canShareInvite)
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
            .background(Brand.paper.ignoresSafeArea())
            .overlay(alignment: .top) { Rectangle().fill(Brand.hairline).frame(height: 1) }
        }
        .sheet(isPresented: $showingQR) {
            NavigationStack {
                VStack(spacing: 16) {
                    InviteQRView(link: meet.inviteLink).frame(maxWidth: 280)
                    Text("Drivers scan this with their camera to open the meet.")
                        .font(.subheadline).foregroundStyle(Brand.quietText).multilineTextAlignment(.center)
                }
                .padding(24)
                .navigationTitle("Scan to open this meet")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { showingQR = false } } }
            }
            .presentationDetents([.medium, .large])
        }
        .navigationTitle(meet.title)
        .navigationBarTitleDisplayMode(.inline)
        .alert("This meet is full", isPresented: $fullAlert) {}
        .sheet(isPresented: $editing) { EditMeetView(meet: meet) }
        .sheet(isPresented: $addingToCalendar) { AddToCalendarView(meet: meet).ignoresSafeArea() }
        .confirmationDialog("Cancel \(meet.title)?", isPresented: $confirmingCancel, titleVisibility: .visible) {
            Button("Cancel meet", role: .destructive) {
                MeetStore.shared.cancel(meetId: meet.id)
                router.path = []
            }
            Button("Keep it", role: .cancel) {}
        } message: {
            Text("It disappears for everyone, with all their answers. This can't be undone.")
        }
    }

    /// Your answer is filled in its colour with a tick; the others are outlined, so they still
    /// read as buttons you can tap.
    @ViewBuilder
    private func answerButton(_ title: String, _ status: RsvpStatus, _ mine: RsvpStatus?, _ meet: Meet) -> some View {
        let action: () -> Void = {
            let ok = MeetStore.shared.rsvp(meetId: meet.id, rsvp: Rsvp(driver: me, car: MeetStore.shared.myCar(), status: status, userId: ""))
            if !ok { fullAlert = true }
            if ok && status == .going { MeetReminders.askIfNeeded() }
        }
        if mine == status {
            Button(action: action) { Text("✓ \(title)").lineLimit(1).frame(maxWidth: .infinity, minHeight: 30) }
                .buttonStyle(MainButtonStyle(fill: answerColor(status), ink: .white))
        } else {
            Button(action: action) { Text(title).lineLimit(1).frame(maxWidth: .infinity, minHeight: 30) }
                .buttonStyle(LineButtonStyle())
        }
    }

    /// Each answer keeps its meaning's colour: green going, amber maybe, grey can't.
    private func answerColor(_ status: RsvpStatus) -> Color {
        switch status {
        case .going: return Brand.together
        case .maybe: return Brand.maybe
        default: return Brand.ended
        }
    }

    private func openGoogleMaps(_ place: LatLng) {
        let app = NavigationHandoff.googleMapsApp(to: place)
        openURL(UIApplication.shared.canOpenURL(app) ? app : NavigationHandoff.googleMapsWeb(to: place))
    }
}

/// One meet in the list: its day as a calendar tile, the route, and tags for your answer and room left.
private struct MeetRow: View {
    let meet: Meet

    var body: some View {
        let mine = MeetStore.shared.myRsvp(meet: meet)?.status
        let time = Date(timeIntervalSince1970: TimeInterval(meet.startsAtEpochMs) / 1000).formatted(date: .omitted, time: .shortened)
        VStack(alignment: .leading, spacing: 12) {
            RoutePreview(meet: meet, height: 112)
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            HStack(alignment: .top, spacing: 14) {
                DateTile(meet: meet)
                VStack(alignment: .leading, spacing: 4) {
                    Text(meet.title).font(Brand.title(17))
                    Text("\(time) · \(meet.meetingPoint.name) → \(meet.destination.name)")
                        .font(.subheadline).foregroundStyle(Brand.quietText).lineLimit(2)
                    HStack(spacing: 6) {
                        InvitedPill(meet: meet)
                        if mine == .going { Pill(text: "You're going", fill: Brand.togetherPill, ink: .white) }
                        if mine == .maybe { Pill(text: "Maybe", fill: Brand.warningSurface, ink: Brand.onWarning) }
                        if meet.isFull {
                            Pill(text: "Full")
                        } else {
                            Pill(text: "\(meet.going.count)/\(meet.maxCars) cars")
                        }
                        if meet.demo { Pill(text: "Practice", outlined: true) }
                    }
                    .padding(.top, 2)
                }
            }
        }
        .padding(.vertical, 6)
    }
}
