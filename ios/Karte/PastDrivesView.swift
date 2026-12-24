import Shared
import SwiftUI

/// The organiser's past drives: for each meet you ran, who came and who reached the finish.
struct PastDrivesView: View {
    @State private var drives: [PastDrive]?
    @State private var problem: String?
    @State private var loading = false
    @State private var open: Set<String> = []
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        List {
            Group {
                Section {
                    Text("Who came on meets you organised")
                        .font(.body)
                        .foregroundStyle(Brand.quietText)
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
                                    .foregroundStyle(Brand.quietText)
                            }
                            .padding(.vertical, 4)
                        }
                    }
                    ForEach(drives, id: \.meetId) { drive in
                        Section { driveRows(drive) }
                    }
                } else if let problem, !loading {
                    Section {
                        Text(problem)
                        // Clears the error and shows the spinner while it loads again.
                        Button("Try again") { Task { await load() } }
                            .frame(minHeight: 44)
                    }
                } else {
                    Section {
                        HStack { Spacer(); ProgressView(); Spacer() }.padding(.vertical, 12)
                    }
                }
            }
            .listRowBackground(Brand.surface)
        }
        .onPaper()
        .navigationTitle("Past drives")
        .refreshable { await load() }
        .task { await load() }
    }

    @ViewBuilder
    private func driveRows(_ drive: PastDrive) -> some View {
        let expanded = open.contains(drive.meetId)
        // With large text the headline gets its own line, so the meet's name isn't squeezed.
        let largeText = typeSize >= .accessibility1
        Button {
            if expanded { open.remove(drive.meetId) } else { open.insert(drive.meetId) }
        } label: {
            VStack(alignment: .leading, spacing: 6) {
                if largeText {
                    titleBlock(drive)
                    headline(drive)
                } else {
                    HStack(alignment: .firstTextBaseline, spacing: 12) {
                        titleBlock(drive)
                        Spacer()
                        headline(drive)
                    }
                }
                HStack {
                    Text(drive.detail).font(.subheadline).foregroundStyle(Brand.quietText)
                    Spacer()
                    if drive.hasPeople {
                        Text(expanded ? "Hide" : "Who")
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(Brand.accent)
                    }
                }
            }
            .padding(.vertical, 4)
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(drive.spokenLabel)
        .accessibilityHint(drive.hasPeople ? drive.spokenHint(expanded: expanded) : "")
        .accessibilityAddTraits(.isButton)
        .accessibilityValue(drive.hasPeople ? (expanded ? "Expanded" : "Collapsed") : "")
        if expanded {
            if !drive.came.isEmpty {
                SectionLabel(text: "Came")
                ForEach(Array(drive.came.enumerated()), id: \.offset) { _, d in
                    PersonRow(
                        name: d.name,
                        car: d.car,
                        // Amber: came but didn't reach the finish (the "watch the gap" colour).
                        dot: d.arrived ? Brand.together : Brand.spread,
                        note: d.arrived ? "Reached the finish" : "Didn't reach the finish"
                    )
                }
            }
            if !drive.noShows.isEmpty {
                SectionLabel(text: "Said going, didn't come")
                ForEach(Array(drive.noShows.enumerated()), id: \.offset) { _, name in
                    PersonRow(name: name, car: "", dot: Color(.systemGray3), note: "No show")
                }
            }
        }
    }

    private func titleBlock(_ drive: PastDrive) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            // The same "MON 14 DEC 2026" as Android, from the shared code.
            Text(drive.dateText)
                .font(.caption.weight(.semibold))
                .foregroundStyle(Brand.quietText)
            Text(drive.title).font(Brand.title(17)).lineLimit(2)
        }
    }

    private func headline(_ drive: PastDrive) -> some View {
        Text(drive.headline)
            .font(Brand.title(20, .title3))
            // Green only when everyone who drove reached the finish (green means "together").
            .foregroundStyle(drive.headlineIsGood ? Brand.togetherText : Color.primary)
    }

    private func load() async {
        await MainActor.run {
            problem = nil
            loading = true
        }
        let (list, error): ([PastDrive]?, String?) = await withCheckedContinuation { done in
            MeetStore.shared.loadPastDrives { list, error in done.resume(returning: (list, error)) }
        }
        await MainActor.run {
            if let list { drives = list }
            problem = error
            loading = false
        }
    }
}

/// "CAME", "SAID GOING, DIDN'T COME": the same small headings as Android.
private struct SectionLabel: View {
    let text: String

    var body: some View {
        Text(text.uppercased())
            .font(.caption.weight(.bold))
            .foregroundStyle(Brand.quietText)
            .padding(.top, 4)
            .accessibilityAddTraits(.isHeader)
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
                    Text(car).font(.caption).foregroundStyle(Brand.quietText)
                }
            }
            Spacer()
            Text(note).font(.caption).foregroundStyle(Brand.quietText)
        }
        .frame(minHeight: 44)
        .accessibilityElement(children: .combine)
    }
}
