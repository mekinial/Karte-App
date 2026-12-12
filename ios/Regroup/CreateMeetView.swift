import Shared
import SwiftUI

/// The organiser's form for a new meet. Places come from a fixed list until there is place search
/// (MKLocalSearch would do it on iPhone at no cost).
struct CreateMeetView: View {
    @EnvironmentObject private var router: Router
    @State private var title = ""
    @State private var startsAt = Calendar.current.date(byAdding: .day, value: 1, to: Self.nextHour()) ?? Date()
    @State private var start: Place?
    @State private var stop: Place?
    @State private var finish: Place?
    @State private var via: [LatLng] = []
    @State private var loaded: GpxRoute?
    @State private var maxCars = 10
    @State private var notes = ""
    @State private var tried = false

    private var draft: MeetDraft {
        MeetDraft(
            title: title,
            startsAtEpochMs: Int64(startsAt.timeIntervalSince1970 * 1000),
            meetingPoint: start,
            destination: finish,
            stops: stop.map { [$0] } ?? [],
            maxCars: Int32(maxCars),
            notes: notes,
            via: via,
            loadedRoute: loaded
        )
    }

    var body: some View {
        let problems = draft.problems(nowEpochMs: Self.nowMs())
        Form {
            Section {
                TextField("Name", text: $title)
                DatePicker("Starts", selection: $startsAt, in: Date()..., displayedComponents: [.date, .hourAndMinute])
            }
            Section("Route") {
                placePicker("Meet at", $start, optional: false)
                placePicker("Stop on the way", $stop, optional: true)
                placePicker("Finish", $finish, optional: false)
                RouteShaperView(start: start, stops: stop.map { [$0] } ?? [], finish: finish, via: $via, loaded: $loaded)
            }
            Section {
                Stepper(
                    "Most cars: \(maxCars)",
                    value: $maxCars,
                    in: Int(MeetDraft.companion.MIN_CARS)...Int(MeetDraft.companion.MAX_CARS)
                )
                TextField("Notes for drivers", text: $notes, axis: .vertical)
                    // The same limit as Android and the backend.
                    .onChange(of: notes) { _, text in if text.count > 500 { notes = String(text.prefix(500)) } }
                    .lineLimit(2...5)
            }
            if tried && !problems.isEmpty {
                Section {
                    ForEach(problems, id: \.self) { Text($0).foregroundStyle(.red) }
                }
            }
            // The form's one action, drawn as a filled button (as on Android) rather than a row of text.
            Section {
                Button {
                    tried = true
                    if let meet = MeetStore.shared.create(
                        draft: draft,
                        organiser: MeetStore.shared.myName(),
                        organiserCar: MeetStore.shared.myCar(),
                        nowEpochMs: Self.nowMs()
                    ) {
                        router.path = [.meet(meet.id)]
                    }
                } label: {
                    Text("Create meet").font(.headline).foregroundStyle(Brand.onGreen).frame(maxWidth: .infinity, minHeight: 34)
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.large)
                .listRowBackground(Color.clear)
                .listRowInsets(EdgeInsets())
            }
        }
        .navigationTitle("New meet")
    }

    private func placePicker(_ label: String, _ selection: Binding<Place?>, optional: Bool) -> some View {
        Picker(label, selection: selection) {
            Text(optional ? "No stop" : "Choose").tag(Place?.none)
            ForEach(KnownPlaces.shared.all, id: \.name) { place in
                Text(place.name).tag(Optional(place))
            }
        }
    }

    private static func nowMs() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

    private static func nextHour() -> Date {
        let calendar = Calendar.current
        let now = Date()
        let hour = calendar.dateInterval(of: .hour, for: now)?.start ?? now
        return calendar.date(byAdding: .hour, value: 1, to: hour) ?? now
    }
}
