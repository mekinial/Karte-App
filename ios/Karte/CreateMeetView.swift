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
        // The same sections, in the same order, as Android: When, Route, Cars and notes.
        Form {
            Section {
                TextField("Name", text: $title)
                    .listRowBackground(missing(title.trimmingCharacters(in: .whitespaces).isEmpty))
            }
            Section("When") {
                DatePicker("Start time", selection: $startsAt, in: Date()..., displayedComponents: [.date, .hourAndMinute])
            }
            Section("Route") {
                placePicker("Meet at", $start, optional: false).listRowBackground(missing(start == nil))
                placePicker("Stop on the way (optional)", $stop, optional: true)
                placePicker("Finish", $finish, optional: false).listRowBackground(missing(finish == nil))
                RouteShaperView(start: start, stops: stop.map { [$0] } ?? [], finish: finish, via: $via, loaded: $loaded)
            }
            Section("Cars and notes") {
                Stepper(
                    "Car limit: \(maxCars)",
                    value: $maxCars,
                    in: Int(MeetDraft.companion.MIN_CARS)...Int(MeetDraft.companion.MAX_CARS)
                )
                TextField("Notes for drivers", text: $notes, axis: .vertical)
                    // The same limit as Android and the backend.
                    .onChange(of: notes) { _, text in if text.count > 500 { notes = String(text.prefix(500)) } }
                    .lineLimit(2...5)
            }
        }
        // The main action is pinned at the bottom within thumb reach, as on Android and the meet page.
        .safeAreaInset(edge: .bottom) {
            VStack(alignment: .leading, spacing: 6) {
                if tried {
                    ForEach(problems, id: \.self) { Text($0).font(.subheadline).foregroundStyle(Brand.redText) }
                }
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
            }
            .padding(.horizontal, 16)
            .padding(.top, 10)
            .padding(.bottom, 8)
            .frame(maxWidth: .infinity)
            .background(.bar)
        }
        .navigationTitle("New meet")
    }

    /// Tints a row red when it still needs filling in after Create meet was tapped.
    private func missing(_ isMissing: Bool) -> Color? {
        tried && isMissing ? Brand.redText.opacity(0.14) : nil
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
