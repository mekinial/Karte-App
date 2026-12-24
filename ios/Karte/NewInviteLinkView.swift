import Shared
import SwiftUI

/// "Make a new invite link" beside Show QR code, for the organiser of a shared meet whose link was
/// shared too widely. A plain row behind a confirm dialog; afterwards Invite and the QR code use the
/// new link (the store swaps it on the meet). The same words as on Android (`MeetLinks`).
struct NewInviteLinkRow: View {
    let meet: Meet
    @State private var confirming = false
    @State private var making = false
    @State private var result: String?

    var body: some View {
        if MeetStore.shared.canMakeNewLink(meet: meet) {
            Button {
                confirming = true
            } label: {
                HStack {
                    Text(making ? MeetLinks.shared.NEW_LINK_BUSY : MeetLinks.shared.NEW_LINK)
                    Spacer()
                    if making { ProgressView() }
                }
            }
            .disabled(making)
            .confirmationDialog(MeetLinks.shared.NEW_LINK_CONFIRM_TITLE, isPresented: $confirming, titleVisibility: .visible) {
                Button(MeetLinks.shared.NEW_LINK_CONFIRM, role: .destructive) {
                    // Set here, before the task starts, so a second tap can't make two new links.
                    guard !making else { return }
                    making = true
                    result = nil
                    Task { await make() }
                }
                Button(MeetLinks.shared.NEW_LINK_CANCEL, role: .cancel) {}
            } message: {
                Text(MeetLinks.shared.NEW_LINK_CONFIRM_TEXT)
            }
            if let result {
                Text(result).font(.subheadline).foregroundStyle(Brand.quietText)
            }
        }
    }

    private func make() async {
        let text: String = await withCheckedContinuation { done in
            MeetStore.shared.makeNewLink(meetId: meet.id) { text in done.resume(returning: text) }
        }
        await MainActor.run {
            result = text
            making = false
        }
    }
}
