import Shared
import SwiftUI

/// "Invite past drivers" on an upcoming meet's page, for its organiser: invites everyone who came
/// on their earlier drives. A plain row in the organiser's section, so it doesn't compete with Start convoy.
struct InvitePastDriversRow: View {
    let meet: Meet
    @State private var sending = false
    @State private var result: String?

    var body: some View {
        if MeetStore.shared.canInvitePastDrivers(meet: meet, nowEpochMs: Int64(Date().timeIntervalSince1970 * 1000)) {
            Button {
                Task { await send() }
            } label: {
                HStack {
                    Text(sending ? "Inviting…" : "Invite past drivers")
                    Spacer()
                    if sending { ProgressView() }
                }
            }
            .disabled(sending)
            if let result {
                Text(result).font(.subheadline).foregroundStyle(.secondary)
            }
        }
    }

    private func send() async {
        sending = true
        result = nil
        let text: String = await withCheckedContinuation { done in
            MeetStore.shared.invitePastDrivers(meetId: meet.id) { text in done.resume(returning: text) }
        }
        await MainActor.run {
            result = text
            sending = false
        }
    }
}

/// "Invited by Aisha", in the accent colour, on a meet you were invited to and haven't answered.
struct InvitedPill: View {
    let meet: Meet

    var body: some View {
        if let label = MeetStore.shared.invitedLabel(meet: meet) {
            Pill(text: label, fill: Brand.greenSoft, ink: Brand.onGreenSoft)
        }
    }
}
