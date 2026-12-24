import SwiftUI
import Shared

/// The first thing a new driver sees: what Karte is, in three lines, then their name and car.
/// Replaces the bare name sheet, so nobody lands on a list of meets with no idea what this is.
struct WelcomeView: View {
    /// Called after "Let's go". The real profile save also hides this screen by itself.
    var onDone: () -> Void = {}
    @State private var name = ""
    @State private var car = ""
    @FocusState private var focused: Bool
    @State private var recovering = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Image("Logo")
                    .resizable()
                    .frame(width: 88, height: 88)
                    .clipShape(Brand.panel)
                    .accessibilityHidden(true)
                Text("Karte").font(Brand.title(38, .largeTitle))
                Text("Drive together. Nobody lost.").font(.title3).foregroundStyle(Brand.quietText)

                VStack(alignment: .leading, spacing: 14) {
                    point(.pin, "Plan a meet", "Meeting point, stops and finish. Friends answer Going, Maybe or Can't.")
                    point(.car, "See the whole convoy", "Every car on one map, and a warning the moment someone falls behind.")
                    point(.lock, "Private", "No sign-up. Your location goes only to your convoy, and is never stored.")
                }
                .padding(.vertical, 8)

                Text("What should other drivers call you?").font(Brand.title(17))
                TextField("Your name", text: $name)
                    .textContentType(.givenName)
                    .focused($focused)
                    .padding(14)
                    .background(Brand.surface, in: Brand.control)
                    .overlay { Brand.control.strokeBorder(Brand.outline, lineWidth: 1) }
                TextField("Your car (optional)", text: $car)
                    .padding(14)
                    .background(Brand.surface, in: Brand.control)
                    .overlay { Brand.control.strokeBorder(Brand.outline, lineWidth: 1) }
                Button {
                    focused = false
                    MeetStore.shared.saveProfile(
                        name: String(name.trimmingCharacters(in: .whitespaces).prefix(40)),
                        car: String(car.trimmingCharacters(in: .whitespaces).prefix(60))
                    )
                    onDone()
                } label: {
                    Text("Let's go").frame(maxWidth: .infinity, minHeight: 34)
                }
                .buttonStyle(MainButtonStyle())
                .disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)

                Button("Already have an account? Get it back") { recovering = true }
                    .font(.body.weight(.semibold))
                    .frame(maxWidth: .infinity, minHeight: 44)
            }
            .frame(maxWidth: 560, alignment: .leading)
            .padding(.horizontal, 24)
            .padding(.vertical, 32)
            .frame(maxWidth: .infinity)
        }
        .background(Brand.paper.ignoresSafeArea())
        .scrollDismissesKeyboard(.interactively)
        .toolbar(.hidden, for: .navigationBar)
        .sheet(isPresented: $recovering) {
            NavigationStack {
                EmailCodeView(flow: .recover, showsCancel: true) { recovering = false }
            }
        }
    }

    private func point(_ icon: KarteIcon, _ title: String, _ body: String) -> some View {
        HStack(alignment: .top, spacing: 14) {
            Image(systemName: icon.symbol)
                .font(.system(size: 19, weight: .semibold))
                .foregroundStyle(Brand.onSoft)
                .frame(width: 44, height: 44)
                .background(Brand.soft, in: Brand.control)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(Brand.title(17))
                Text(body).font(.subheadline).foregroundStyle(Brand.quietText)
            }
        }
    }
}
