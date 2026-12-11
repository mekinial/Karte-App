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
                NavigationLink(value: Screen.meet(meet.id)) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(meet.title).font(.headline)
                        Text(whenText(meet)).font(.subheadline)
                        Text("From \(meet.meetingPoint.name) to \(meet.destination.name)")
                            .font(.caption).foregroundStyle(.secondary)
                        Text("\(meet.going.count) going · \(meet.isFull ? "Full" : "\(meet.spotsLeft) spots left")\(meet.demo ? " · practice" : "")")
                            .font(.caption).bold()
                    }
                    .padding(.vertical, 4)
                }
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
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text("Driving as \(account.me.name) · \(account.me.car.isEmpty ? "no car set" : account.me.car)")
                    .font(.subheadline)
                Text(status).font(.caption).foregroundStyle(account.notice == nil ? Color.secondary : Color.red)
            }
            Spacer()
            Button("Change", action: onEdit).buttonStyle(.borderless)
            if account.notice != nil && !account.online {
                Button("Retry") { MeetStore.shared.connect() }.buttonStyle(.borderless)
            }
        }
    }

    private var status: String {
        if let notice = account.notice { return notice }
        if account.online { return "Online: meets are shared with other drivers" }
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
                Text("\(whenText(meet)) · organised by \(meet.organiser)")
                Button("Add to calendar") { addingToCalendar = true }
                if !meet.notes.isEmpty { Text(meet.notes).foregroundStyle(.secondary) }
                if meet.demo {
                    Text("Practice meet: only on this phone, and its convoy is simulated.")
                        .font(.caption).foregroundStyle(.secondary)
                }
            }
            Section("Route · \(meet.routeSummary)") {
                Text("Meet at: \(meet.meetingPoint.name)")
                ForEach(meet.stops, id: \.name) { Text("Stop: \($0.name)") }
                Text("Finish: \(meet.destination.name)")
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
                    answerButton("Can't make it", .notGoing, mine, meet)
                }
            }
            Section("\(meet.going.count) of \(meet.maxCars) cars going") {
                ForEach(meet.going, id: \.driver) { Text("\($0.driver) · \($0.car)") }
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

    private func answerButton(_ title: String, _ status: RsvpStatus, _ mine: RsvpStatus?, _ meet: Meet) -> some View {
        Button(title) {
            let ok = MeetStore.shared.rsvp(meetId: meet.id, rsvp: Rsvp(driver: me, car: MeetStore.shared.myCar(), status: status, userId: ""))
            if !ok { fullAlert = true }
            if ok && status == .going { MeetReminders.askIfNeeded() }
        }
        .buttonStyle(.bordered)
        .tint(mine == status ? .accentColor : .gray)
    }

    private func openGoogleMaps(_ place: LatLng) {
        let app = NavigationHandoff.googleMapsApp(to: place)
        openURL(UIApplication.shared.canOpenURL(app) ? app : NavigationHandoff.googleMapsWeb(to: place))
    }
}
