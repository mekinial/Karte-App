import Shared
import SwiftUI

private func whenText(_ meet: Meet) -> String {
    let date = Date(timeIntervalSince1970: TimeInterval(meet.startsAtEpochMs) / 1000)
    return date.formatted(date: .abbreviated, time: .shortened)
}

private var me: String { ConvoySimulator.shared.ME }

struct MeetListView: View {
    @ObservedObject private var store = MeetsObserver.shared

    var body: some View {
        List(store.meets, id: \.id) { meet in
            NavigationLink(value: Screen.meet(meet.id)) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(meet.title).font(.headline)
                    Text(whenText(meet)).font(.subheadline)
                    Text("From \(meet.meetingPoint.name) to \(meet.destination.name)")
                        .font(.caption).foregroundStyle(.secondary)
                    Text("\(meet.going.count) going · \(meet.isFull ? "Full" : "\(meet.spotsLeft) spots left")")
                        .font(.caption).bold()
                }
                .padding(.vertical, 4)
            }
        }
        .navigationTitle("Upcoming meets")
        .toolbar {
            NavigationLink(value: Screen.createMeet) {
                Label("New meet", systemImage: "plus")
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

    var body: some View {
        if let meet = store.meets.first(where: { $0.id == meetId }) {
            content(meet)
        } else {
            Text("This meet is no longer listed.")
        }
    }

    private func content(_ meet: Meet) -> some View {
        let mine = meet.rsvpOf(driver: me)?.status
        return List {
            Section {
                Text("\(whenText(meet)) · organised by \(meet.organiser)")
                if !meet.notes.isEmpty { Text(meet.notes).foregroundStyle(.secondary) }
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
                    answerButton(meet.canGo(driver: me) ? "Going" : "Full", .going, mine, meet)
                        .disabled(!meet.canGo(driver: me))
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
                    ConvoySimulator.shared.startConvoy(meet: meet)
                    router.path.append(.convoy)
                }
                .buttonStyle(.borderedProminent)
                ShareLink("Invite drivers", item: "Join \"\(meet.title)\" on Regroup: \(meet.inviteLink)")
            } footer: {
                Text("Your location is shared with this convoy only from Start convoy until End convoy. Nothing is shared between meets.")
            }
            Section("Scan to open this meet") {
                InviteQRView(link: meet.inviteLink)
                    .frame(maxWidth: .infinity)
            }
        }
        .navigationTitle(meet.title)
        .alert("This meet is full", isPresented: $fullAlert) {}
    }

    private func answerButton(_ title: String, _ status: RsvpStatus, _ mine: RsvpStatus?, _ meet: Meet) -> some View {
        Button(title) {
            let ok = MeetStore.shared.rsvp(meetId: meet.id, rsvp: Rsvp(driver: me, car: "My car", status: status))
            if !ok { fullAlert = true }
        }
        .buttonStyle(.bordered)
        .tint(mine == status ? .accentColor : .gray)
    }

    private func openGoogleMaps(_ place: LatLng) {
        let app = NavigationHandoff.googleMapsApp(to: place)
        openURL(UIApplication.shared.canOpenURL(app) ? app : NavigationHandoff.googleMapsWeb(to: place))
    }
}
