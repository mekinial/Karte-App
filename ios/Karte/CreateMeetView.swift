import Shared
import SwiftUI

/// The organiser's form for a new meet. Places are searched for by name, or picked from a short list (PlaceSheet).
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
            Group {
                Section {
                    TextField("Name", text: $title)
                        .listRowBackground(missing(title.trimmingCharacters(in: .whitespaces).isEmpty))
                }
                Section("When") {
                    DatePicker("Start time", selection: $startsAt, in: Date()..., displayedComponents: [.date, .hourAndMinute])
                }
                Section("Route") {
                    PlaceField(label: "Meet at", chosen: $start, near: finish?.location).listRowBackground(missing(start == nil))
                    PlaceField(label: "Stop on the way (optional)", chosen: $stop, near: (start ?? finish)?.location, optional: true)
                    PlaceField(label: "Finish", chosen: $finish, near: (stop ?? start)?.location).listRowBackground(missing(finish == nil))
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
            .listRowBackground(Brand.surface)
        }
        .onPaper()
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
                    Text("Create meet").frame(maxWidth: .infinity, minHeight: 34)
                }
                .buttonStyle(MainButtonStyle())
            }
            .padding(.horizontal, 16)
            .padding(.top, 10)
            .padding(.bottom, 8)
            .frame(maxWidth: .infinity)
            .background(Brand.paper.ignoresSafeArea())
            .overlay(alignment: .top) { Rectangle().fill(Brand.hairline).frame(height: 1) }
        }
        .navigationTitle("New meet")
    }

    /// Tints a row red when it still needs filling in after Create meet was tapped.
    private func missing(_ isMissing: Bool) -> some View {
        Brand.surface.overlay(tried && isMissing ? Brand.redText.opacity(0.14) : .clear)
    }

    private static func nowMs() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

    private static func nextHour() -> Date {
        let calendar = Calendar.current
        let now = Date()
        let hour = calendar.dateInterval(of: .hour, for: now)?.start ?? now
        return calendar.date(byAdding: .hour, value: 1, to: hour) ?? now
    }
}
