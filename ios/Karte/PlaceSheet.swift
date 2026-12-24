import Shared
import SwiftUI

/// Choosing a place for a new meet: search by name, or pick a popular one, as on Android.
/// `near` is a place already chosen for this meet, so results around it come first.
struct PlaceSheet: View {
    let title: String
    let near: LatLng?
    let optional: Bool
    /// nil for "No stop".
    let onPick: (Place?) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var found: [FoundPlace] = []
    /// What to say instead of results: nothing found, or the search failed.
    @State private var message: String?
    @State private var searching = false
    @State private var running: Watcher?

    var body: some View {
        NavigationStack {
            List {
                Group {
                    Section {
                        HStack(spacing: 10) {
                            TextField(PlaceSearch.shared.HINT, text: $query)
                                .submitLabel(.search)
                                .autocorrectionDisabled()
                                .onSubmit(search)
                            if searching {
                                ProgressView()
                            } else {
                                Button("Search", action: search)
                                    .buttonStyle(.borderless)
                                    .disabled(!PlaceSearch.shared.canSearch(query: query))
                            }
                        }
                        .frame(minHeight: 36)
                        if let message { Text(message).font(.subheadline) }
                    }
                    if found.isEmpty {
                        if optional {
                            Section { row("No stop", "") { pick(nil) } }
                        }
                        Section(PlaceSearch.shared.POPULAR) {
                            ForEach(KnownPlaces.shared.all, id: \.name) { place in
                                row(place.name, "") { pick(place) }
                            }
                        }
                    } else {
                        Section {
                            ForEach(Array(found.enumerated()), id: \.offset) { _, result in
                                row(result.title, result.detail) { pick(result.place) }
                            }
                        } footer: {
                            Text(PlaceSearch.shared.CREDIT)
                        }
                    }
                }
                .listRowBackground(Brand.surface)
            }
            .onPaper()
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
            }
        }
        .onDisappear { running?.cancel() }
    }

    private func row(_ name: String, _ detail: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 2) {
                Text(name).foregroundStyle(Color.primary)
                if !detail.isEmpty { Text(detail).font(.caption).foregroundStyle(Color.secondary) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
        }
    }

    private func pick(_ place: Place?) {
        onPick(place)
        dismiss()
    }

    /// Once per tap on Search, never while typing: the server is a free, shared one.
    private func search() {
        guard PlaceSearch.shared.canSearch(query: query), !searching else { return }
        searching = true
        message = nil
        running = PlaceSearch.shared.search(query: query, near: near) { answer in
            DispatchQueue.main.async {
                searching = false
                found = answer ?? []
                if let answer {
                    message = answer.isEmpty ? PlaceSearch.shared.NOTHING : nil
                } else {
                    message = PlaceSearch.shared.FAILED
                }
            }
        }
    }
}

/// One place on the new-meet form: its label and what's chosen. Tap to choose.
struct PlaceField: View {
    let label: String
    @Binding var chosen: Place?
    let near: LatLng?
    var optional = false
    @State private var choosing = false

    var body: some View {
        Button { choosing = true } label: {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(label).font(.caption).foregroundStyle(Color.secondary)
                    Text(chosen?.name ?? (optional ? "None" : "Choose a place"))
                        .foregroundStyle(chosen == nil ? Color.secondary : Color.primary)
                }
                Spacer()
                Text(chosen == nil ? "Choose" : "Change").font(.subheadline.weight(.semibold)).foregroundStyle(Brand.accent)
            }
            .contentShape(Rectangle())
        }
        .sheet(isPresented: $choosing) {
            PlaceSheet(title: label.replacingOccurrences(of: " (optional)", with: ""), near: near, optional: optional) { chosen = $0 }
        }
    }
}
