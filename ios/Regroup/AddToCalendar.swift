import EventKit
import EventKitUI
import Shared
import SwiftUI

/// The system "New Event" screen, filled in for a meet. On iOS 17 this runs outside the app,
/// so Regroup needs no calendar permission: the driver just taps Add.
struct AddToCalendarView: UIViewControllerRepresentable {
    let meet: Meet
    @Environment(\.dismiss) private var dismiss

    func makeUIViewController(context: Context) -> EKEventEditViewController {
        let store = EKEventStore()
        let event = EKEvent(eventStore: store)
        event.title = meet.title
        event.startDate = Date(timeIntervalSince1970: Double(meet.startsAtEpochMs) / 1000)
        event.endDate = Date(timeIntervalSince1970: Double(meet.estimatedEndEpochMs) / 1000)
        event.location = meet.meetingPoint.name
        event.notes = meet.calendarNotes
        let controller = EKEventEditViewController()
        controller.eventStore = store
        controller.event = event
        controller.editViewDelegate = context.coordinator
        return controller
    }

    func updateUIViewController(_ controller: EKEventEditViewController, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(dismiss: dismiss) }

    final class Coordinator: NSObject, EKEventEditViewDelegate {
        let dismiss: DismissAction
        init(dismiss: DismissAction) { self.dismiss = dismiss }

        func eventEditViewController(_ controller: EKEventEditViewController, didCompleteWith action: EKEventEditViewAction) {
            dismiss()
        }
    }
}
