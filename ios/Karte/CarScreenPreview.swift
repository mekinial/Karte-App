import Shared
import SwiftUI

/// For the screenshot run only (KARTE_CARPLAY_PREVIEW=1): the CarPlay map drawn on the phone at a
/// car screen's shape (800 × 480), so its look can be checked without a car or a Mac. CarPlay's own
/// buttons, bars and alerts are drawn by the car, not by Karte, so they aren't in this picture.
struct CarScreenPreview: View {
    static let on = ProcessInfo.processInfo.environment["KARTE_CARPLAY_PREVIEW"] == "1"

    let state: ConvoyState

    var body: some View {
        ZStack {
            Color.black
            CarPlayMapPreview(state: state)
                .aspectRatio(800.0 / 480.0, contentMode: .fit)
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        }
        .ignoresSafeArea()
        .accessibilityIdentifier("carplay-preview")
    }
}

private struct CarPlayMapPreview: UIViewControllerRepresentable {
    let state: ConvoyState

    func makeUIViewController(context: Context) -> CarPlayMapViewController {
        let controller = CarPlayMapViewController()
        controller.overrideUserInterfaceStyle = .dark // CarPlay is mostly dark
        return controller
    }

    func updateUIViewController(_ controller: CarPlayMapViewController, context: Context) {
        controller.update(state)
    }
}
