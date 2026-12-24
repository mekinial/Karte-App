import Shared
import SwiftUI

/// Lets the organiser move a meet, change how many cars can come, or update the notes.
struct EditMeetView: View {
    let meet: Meet
    @Environment(\.dismiss) private var dismiss
    @State private var startsAt: Date
    @State private var maxCars: Int
    @State private var notes: String

    init(meet: Meet) {
        self.meet = meet
        _startsAt = State(initialValue: Date(timeIntervalSince1970: Double(meet.startsAtEpochMs) / 1000))
        _maxCars = State(initialValue: Int(meet.maxCars))
        _notes = State(initialValue: meet.notes)
    }

    private var startsAtMs: Int64 { Int64(startsAt.timeIntervalSince1970 * 1000) }
    private var nowMs: Int64 { Int64(Date().timeIntervalSince1970 * 1000) }
    private var problems: [String] {
        MeetStore.shared.editProblems(meet: meet, startsAtEpochMs: startsAtMs, maxCars: Int32(maxCars), nowEpochMs: nowMs)
    }

    var body: some View {
        NavigationStack {
            Form {
                Group {
                    DatePicker("Start time", selection: $startsAt, in: Date()..., displayedComponents: [.date, .hourAndMinute])
                    Stepper("Car limit: \(maxCars)", value: $maxCars, in: 2...50)
                    Section("Notes for drivers") {
                        TextField("Notes", text: $notes, axis: .vertical)
                        // The same limit as Android and the backend.
                        .onChange(of: notes) { _, text in if text.count > 500 { notes = String(text.prefix(500)) } }
                    }
                    Section {
                        ForEach(problems, id: \.self) { Text($0).foregroundStyle(.red) }
                    } footer: {
                        Text("Everyone going sees the change straight away.")
                    }
                }
                .listRowBackground(Brand.surface)
            }
            .onPaper()
            .navigationTitle("Edit meet")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        if MeetStore.shared.edit(meetId: meet.id, startsAtEpochMs: startsAtMs, maxCars: Int32(maxCars), notes: notes, nowEpochMs: nowMs) {
                            dismiss()
                        }
                    }
                    .disabled(!problems.isEmpty)
                }
            }
        }
    }
}
