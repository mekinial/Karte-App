import Shared
import SwiftUI

private func whenText(_ meet: Meet) -> String {
    let date = Date(timeIntervalSince1970: TimeInterval(meet.startsAtEpochMs) / 1000)
    return date.formatted(date: .abbreviated, time: .shortened)
}

private var me: String { MeetStore.shared.myName() }

struct MeetListView: View {
    @ObservedObject private var store = MeetsObserver.shared
    @State private var editingProfile = false

    var body: some View {
        List {
            Section {
                AccountRow(account: store.account) { editingProfile = true }
            }
            ForEach(store.meets, id: \.id) { meet in
                NavigationLink(value: Screen.meet(meet.id)) { MeetRow(meet: meet) }
            }
        }
        .refreshable { MeetStore.shared.refresh() }
        .navigationTitle("Upcoming meets")
        .toolbar {
            NavigationLink(value: Screen.createMeet) {
                Label("New meet", systemImage: "plus")
            }
        }
        .sheet(isPresented: Binding(
            get: { editingProfile || store.account.needsProfile },
            set: { if !$0 { editingProfile = false } }
        )) {
            ProfileSheet(account: store.account) { editingProfile = false }
                .interactiveDismissDisabled(store.account.needsProfile)
        }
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
                        .overlay(Circle().stroke(Color(.secondarySystemGroupedBackground), lineWidth: 2))
                }
            VStack(alignment: .leading, spacing: 2) {
                Text(account.me.name).font(.subheadline.weight(.semibold))
                Text(account.me.car.isEmpty ? "no car set" : account.me.car)
                    .font(.caption).foregroundStyle(.secondary)
                if let status {
                    Text(status).font(.caption).foregroundStyle(account.notice == nil ? Color.secondary : Color.red)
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
    @State private var confirmingDelete = false

    var body: some View {
        NavigationStack {
            Form {
                Section(footer: Text("Other drivers in your meets see these.")) {
                    TextField("Name", text: $name)
                    TextField("Car (optional)", text: $car)
                }
                if account.online && !account.needsProfile {
                    Section {
                        Button("Delete my data", role: .destructive) { confirmingDelete = true }
                    }
                }
            }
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
            }
        }
    }
}

struct MeetDetailView: View {
    let meetId: String
    @ObservedObject private var store = MeetsObserver.shared
    @EnvironmentObject private var router: Router
    @Environment(\.openURL) private var openURL
    @State private var fullAlert = false
    @State private var confirmingCancel = false
    @State private var editing = false
    @State private var addingToCalendar = false

    var body: some View {
        Group {
            if let meet = store.meets.first(where: { $0.id == meetId }) {
                content(meet)
            } else {
                // An invite link opened before the meet loaded, or a meet that was cancelled.
                VStack(spacing: 12) {
                    Text(store.account.online ? "This meet isn't listed. It may have been cancelled." : "Loading this meet…")
                    if store.account.online { Button("Try again") { MeetStore.shared.refresh() } }
                }
            }
        }
        // Fresh answers each time the page opens (others may have replied since).
        .onAppear { MeetStore.shared.refresh() }
    }

    private func content(_ meet: Meet) -> some View {
        let mine = MeetStore.shared.myRsvp(meet: meet)?.status
        return List {
            Section {
                HStack(spacing: 14) {
                    DateTile(meet: meet)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(meet.title).font(.title3.bold())
                        Text("\(Date(timeIntervalSince1970: TimeInterval(meet.startsAtEpochMs) / 1000).formatted(date: .omitted, time: .shortened)) · organised by \(meet.organiser)")
                            .font(.subheadline).foregroundStyle(.secondary)
                    }
                }
                Button("Add to calendar") { addingToCalendar = true }
                if !meet.notes.isEmpty { Text(meet.notes).foregroundStyle(.secondary) }
                if meet.demo {
                    Text("Practice meet: only on this phone, and its convoy is simulated.")
                        .font(.caption).foregroundStyle(.secondary)
                }
            }
            Section("Route · \(meet.routeSummary)") {
                RouteTimeline(start: meet.meetingPoint.name, stops: meet.stops.map(\.name), finish: meet.destination.name)
                    .padding(.vertical, 4)
                HStack {
                    Button("Waze to start") { openURL(NavigationHandoff.waze(to: meet.meetingPoint.location)) }
                    Spacer()
                    Button("Maps to start") { openGoogleMaps(meet.meetingPoint.location) }
                }
                .buttonStyle(.bordered)
            }
            Section("Are you coming?") {
                HStack {
                    answerButton(MeetStore.shared.canIGo(meet: meet) ? "Going" : "Full", .going, mine, meet)
                        .disabled(!MeetStore.shared.canIGo(meet: meet))
                    answerButton("Maybe", .maybe, mine, meet)
                    answerButton("Can't", .notGoing, mine, meet)
                }
            }
            Section("\(meet.going.count) of \(meet.maxCars) cars going") {
                ProgressView(value: Double(meet.going.count), total: Double(max(meet.maxCars, 1)))
                ForEach(meet.going, id: \.driver) { r in
                    HStack(spacing: 12) {
                        Initials(name: r.driver)
                        VStack(alignment: .leading, spacing: 1) {
                            Text(r.driver == meet.organiser ? "\(r.driver) · organiser" : r.driver).font(.subheadline.weight(.semibold))
                            if !r.car.isEmpty { Text(r.car).font(.caption).foregroundStyle(.secondary) }
                        }
                    }
                }
                if !meet.maybe.isEmpty {
                    Text("Maybe: " + meet.maybe.map(\.driver).joined(separator: ", "))
                        .font(.caption).foregroundStyle(.secondary)
                }
            }
            Section {
                Button("Start convoy") {
                    ConvoySession.shared.startConvoy(meet: meet)
                    router.path.append(.convoy)
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.large)
                .frame(maxWidth: .infinity)
                // A shared meet's convoy is for drivers who are going; practice meets can be watched.
                .disabled(!meet.demo && mine != .going)
                ShareLink("Invite drivers", item: "Join \"\(meet.title)\" on Regroup: \(meet.inviteLink)")
            } footer: {
                Text("Your location is shared with this convoy only from Start convoy until End convoy. Nothing is shared between meets.")
            }
            if MeetStore.shared.isMine(meet: meet) {
                Section {
                    Button("Edit time, cars or notes") { editing = true }
                    Button("Cancel this meet", role: .destructive) { confirmingCancel = true }
                }
            }
            Section("Scan to open this meet") {
                InviteQRView(link: meet.inviteLink)
                    .frame(maxWidth: .infinity)
            }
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

    /// Your answer is filled in its colour with a tick; the others are outlined in green so they still
    /// read as buttons you can tap (grey made them look switched off).
    @ViewBuilder
    private func answerButton(_ title: String, _ status: RsvpStatus, _ mine: RsvpStatus?, _ meet: Meet) -> some View {
        let action: () -> Void = {
            let ok = MeetStore.shared.rsvp(meetId: meet.id, rsvp: Rsvp(driver: me, car: MeetStore.shared.myCar(), status: status, userId: ""))
            if !ok { fullAlert = true }
            if ok && status == .going { MeetReminders.askIfNeeded() }
        }
        if mine == status {
            Button(action: action) { Text("✓ \(title)").lineLimit(1).frame(maxWidth: .infinity, minHeight: 30) }
                .buttonStyle(.borderedProminent)
                .tint(answerColor(status))
        } else {
            Button(action: action) { Text(title).lineLimit(1).frame(maxWidth: .infinity, minHeight: 30) }
                .buttonStyle(.bordered)
                .tint(Brand.together)
        }
    }

    /// Each answer keeps its meaning's colour: green going, amber maybe, grey can't.
    private func answerColor(_ status: RsvpStatus) -> Color {
        switch status {
        case .going: return Brand.together
        case .maybe: return Brand.spread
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
        HStack(alignment: .top, spacing: 14) {
            DateTile(meet: meet)
            VStack(alignment: .leading, spacing: 4) {
                Text(meet.title).font(.headline)
                Text("\(time) · \(meet.meetingPoint.name) → \(meet.destination.name)")
                    .font(.subheadline).foregroundStyle(.secondary).lineLimit(2)
                HStack(spacing: 6) {
                    if mine == .going { Pill(text: "You're going", fill: Brand.together, ink: .white) }
                    if mine == .maybe { Pill(text: "Maybe", fill: Brand.warningSurface, ink: Brand.onWarning) }
                    if meet.isFull {
                        Pill(text: "Full", fill: Brand.cutOff.opacity(0.15), ink: Brand.cutOff)
                    } else {
                        Pill(text: "\(meet.going.count)/\(meet.maxCars) cars")
                    }
                    if meet.demo { Pill(text: "Practice", outlined: true) }
                }
                .padding(.top, 2)
            }
        }
        .padding(.vertical, 6)
    }
}
