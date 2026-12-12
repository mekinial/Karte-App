import Shared
import SwiftUI

/// The organiser's past drives: for each meet you ran, who came and who reached the finish.
struct PastDrivesView: View {
    @State private var drives: [PastDrive]?
    @State private var problem: String?
    @State private var open: Set<String> = []

    var body: some View {
        List {
            Section {
                Text("Who came on meets you organised")
                    .font(.body)
                    .foregroundStyle(.secondary)
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets(top: 0, leading: 4, bottom: 0, trailing: 4))
            }
            if let drives {
                if drives.isEmpty {
                    Section {
                        VStack(alignment: .leading, spacing: 6) {
                            Text("No past drives yet").font(.headline)
                            Text("Once a meet you organise has started, it shows here with who drove and who reached the finish.")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        }
                        .padding(.vertical, 4)
                    }
                }
                ForEach(drives, id: \.meetId) { drive in
                    Section { driveRows(drive) }
                }
            } else if let problem {
                Section {
                    Text(problem)
                    Button("Try again") { Task { await load() } }
                }
            } else {
                Section {
                    HStack { Spacer(); ProgressView(); Spacer() }.padding(.vertical, 12)
                }
            }
        }
        .navigationTitle("Past drives")
        .refreshable { await load() }
        .task { await load() }
    }

    @ViewBuilder
    private func driveRows(_ drive: PastDrive) -> some View {
        let expanded = open.contains(drive.meetId)
        Button {
            if expanded { open.remove(drive.meetId) } else { open.insert(drive.meetId) }
        } label: {
            VStack(alignment: .leading, spacing: 6) {
                HStack(alignment: .firstTextBaseline, spacing: 12) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(dateText(drive).uppercased())
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.secondary)
                        Text(drive.title).font(.headline).lineLimit(2)
                    }
                    Spacer()
                    Text(drive.headline)
                        .font(.title3.weight(.bold))
                        .foregroundStyle(drive.convoyStarted ? Brand.green : .secondary)
                }
                HStack {
                    Text(drive.detail).font(.subheadline).foregroundStyle(.secondary)
                    Spacer()
                    if !drive.came.isEmpty || !drive.noShows.isEmpty {
                        Text(expanded ? "Hide" : "Who")
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(Brand.green)
                    }
                }
            }
            .padding(.vertical, 4)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        if expanded {
            if !drive.came.isEmpty {
                ForEach(Array(drive.came.enumerated()), id: \.offset) { _, d in
                    PersonRow(
                        name: d.name,
                        car: d.car,
                        dot: d.arrived ? Brand.together : Brand.gathering,
                        note: d.arrived ? "Reached the finish" : "Didn't reach the finish"
                    )
                }
            }
            ForEach(Array(drive.noShows.enumerated()), id: \.offset) { _, name in
                PersonRow(name: name, car: "", dot: Color(.systemGray3), note: "No show")
            }
        }
    }

    private func dateText(_ drive: PastDrive) -> String {
        Date(timeIntervalSince1970: TimeInterval(drive.startsAtEpochMs) / 1000)
            .formatted(.dateTime.weekday(.abbreviated).day().month(.abbreviated).year())
    }

    private func load() async {
        let (list, error): ([PastDrive]?, String?) = await withCheckedContinuation { done in
            MeetStore.shared.loadPastDrives { list, error in done.resume(returning: (list, error)) }
        }
        await MainActor.run {
            if let list { drives = list }
            problem = error
        }
    }
}

private struct PersonRow: View {
    let name: String
    let car: String
    let dot: Color
    let note: String

    var body: some View {
        HStack(spacing: 12) {
            Circle().fill(dot).frame(width: 10, height: 10)
            VStack(alignment: .leading, spacing: 1) {
                Text(name).font(.body.weight(.medium))
                if !car.isEmpty {
                    Text(car).font(.caption).foregroundStyle(.secondary)
                }
            }
            Spacer()
            Text(note).font(.caption).foregroundStyle(.secondary)
        }
        .accessibilityElement(children: .combine)
    }
}
