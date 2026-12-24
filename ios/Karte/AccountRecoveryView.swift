import Shared
import SwiftUI

/// Linking an email to the account on this phone, or getting another account back with one
/// (AccountLink in /shared).
enum EmailFlow {
    case keep, recover
}

/// In the profile sheet: whether the account is linked to an email, "Keep my account" when it
/// isn't, and "Get it back" for an account from another phone.
struct KeepAccountSection: View {
    let account: Account
    /// After getting another account back: the sheet's name and car are out of date.
    let onSwitched: () -> Void
    // Watched so "Get it back" updates when a convoy starts or ends.
    @ObservedObject private var convoy = ConvoyStore.shared

    var body: some View {
        Section {
            if account.isLinked {
                HStack(spacing: 10) {
                    Image(systemName: "checkmark.circle.fill").foregroundStyle(Brand.togetherText)
                    Text("Linked to \(account.maskedEmail ?? "")").font(.headline)
                }
                .padding(.vertical, 4)
                .accessibilityElement(children: .combine)
                SignOutOtherPhonesButton()
            } else if account.online && !account.needsProfile {
                NavigationLink {
                    EmailCodeView(flow: .keep)
                } label: {
                    Text("Keep my account").font(.headline).padding(.vertical, 6)
                }
            }
            if AccountLink.shared.convoyBlocksSwitch() {
                Text("Already have an account? End or leave the convoy first.")
                    .foregroundStyle(Brand.quietText)
                    .padding(.vertical, 6)
            } else {
                NavigationLink {
                    EmailCodeView(flow: .recover, onFinished: onSwitched)
                } label: {
                    Text("Already have an account? Get it back").padding(.vertical, 6)
                }
            }
        } footer: {
            if account.isLinked {
                Text("You can get this account back on a new phone with this email.")
            } else if account.online && !account.needsProfile {
                Text("Link an email so you can get your meets back if you lose this phone. No password.")
            }
        }
    }
}

/// Signs this account out on every other phone, so a lost one can't use it.
struct SignOutOtherPhonesButton: View {
    @State private var busy = false
    @State private var result: String?

    var body: some View {
        Button {
            Task { await signOutOthers() }
        } label: {
            HStack {
                Text("Sign out other phones")
                if busy {
                    Spacer()
                    ProgressView()
                }
            }
            .padding(.vertical, 6)
        }
        .disabled(busy)
        if let result {
            Text(result).font(.subheadline).foregroundStyle(Brand.quietText)
        }
    }

    @MainActor
    private func signOutOthers() async {
        busy = true
        let problem: String? = await withCheckedContinuation { done in
            AccountLink.shared.signOutOtherPhones { p in done.resume(returning: p) }
        }
        busy = false
        result = problem ?? "Other phones are signed out of this account."
    }
}

/// The steps of either flow: type an email, then the code that was mailed to it. Getting an
/// account back first says what the account on this phone would leave behind, and afterwards
/// offers to sign out other phones (a lost one).
struct EmailCodeView: View {
    let flow: EmailFlow
    /// Shows a Cancel button (when this is the first page of a sheet).
    var showsCancel = false
    var onFinished: () -> Void = {}

    @Environment(\.dismiss) private var dismiss
    @State private var email = ""
    @State private var code = ""
    @State private var codeSent = false
    @State private var recovered = false
    @State private var busy = false
    @State private var problem: String?
    @State private var warning: String?

    var body: some View {
        Form {
            Group {
                if recovered {
                    Section {
                        Text("You're back in. Your name, car and meets are loading.").font(.headline)
                        Text("Lost your old phone? Sign out other phones so it can't use your account.")
                    }
                    Section {
                        SignOutOtherPhonesButton()
                    }
                    Section {
                        Button {
                            onFinished()
                        } label: {
                            Text("Done").font(.headline).frame(maxWidth: .infinity).padding(.vertical, 6)
                        }
                    }
                } else if !codeSent {
                    Section {
                        Text(flow == .keep
                            ? "Type your email. We'll send a 6-digit code. Your email is only for getting this account back: other drivers never see it."
                            : "Type the email you linked to your account. We'll send a 6-digit code.")
                        if let warning {
                            Text(warning).foregroundStyle(.red)
                        }
                    }
                    Section {
                        TextField("Email", text: $email)
                            .font(.title3)
                            .textContentType(.emailAddress)
                            .keyboardType(.emailAddress)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .submitLabel(.send)
                            .onSubmit { Task { await send() } }
                            .disabled(busy)
                            .padding(.vertical, 4)
                    }
                } else {
                    Section {
                        Text("We sent a code to \(AccountEmail.shared.clean(input: email)). Type it here.")
                        TextField("Code", text: $code)
                            .font(.title.weight(.semibold).monospacedDigit())
                            .textContentType(.oneTimeCode)
                            .keyboardType(.numberPad)
                            .onChange(of: code) { _, typed in
                                let digits = AccountEmail.shared.cleanCode(input: typed)
                                if digits != typed { code = digits }
                            }
                            .disabled(busy)
                            .padding(.vertical, 4)
                    } footer: {
                        Text("No email? Check your spam folder, or send a new code.")
                    }
                    Section {
                        Button("Send a new code") { Task { await send() } }
                            .disabled(busy)
                        Button("Use a different email") {
                            codeSent = false
                            code = ""
                            problem = nil
                        }
                        .disabled(busy)
                    }
                }
                if !recovered, let problem {
                    Section {
                        Text(problem).foregroundStyle(.red)
                    }
                }
                if !recovered {
                    Section {
                        Button {
                            Task {
                                if codeSent { await confirm() } else { await send() }
                            }
                        } label: {
                            HStack {
                                Spacer()
                                if busy {
                                    ProgressView()
                                } else {
                                    Text(codeSent ? "Confirm" : "Send code").font(.headline)
                                }
                                Spacer()
                            }
                            .padding(.vertical, 6)
                        }
                        .disabled(busy || !ready)
                    }
                }
            }
            .listRowBackground(Brand.surface)
        }
        .onPaper()
        .navigationTitle(flow == .keep ? "Keep my account" : "Get your account back")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if showsCancel {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }.disabled(busy)
                }
            }
        }
        .interactiveDismissDisabled(busy)
        .onAppear {
            if flow == .recover { warning = AccountLink.shared.leaveBehindWarning() }
        }
    }

    private var ready: Bool {
        codeSent ? AccountEmail.shared.codeReady(input: code) : AccountEmail.shared.looksValid(input: email)
    }

    @MainActor
    private func send() async {
        guard !busy, AccountEmail.shared.looksValid(input: email) else { return }
        busy = true
        problem = nil
        let typed = email
        let keep = flow == .keep
        let result: String? = await withCheckedContinuation { done in
            if keep {
                AccountLink.shared.sendLinkCode(email: typed) { p in done.resume(returning: p) }
            } else {
                AccountLink.shared.sendRecoveryCode(email: typed) { p in done.resume(returning: p) }
            }
        }
        busy = false
        problem = result
        guard result == nil else { return }
        if keep && MeetStore.shared.currentAccount().isLinked {
            // Already linked to this email: no code needed.
            dismiss()
            onFinished()
        } else {
            codeSent = true
        }
    }

    @MainActor
    private func confirm() async {
        guard !busy, AccountEmail.shared.codeReady(input: code) else { return }
        busy = true
        problem = nil
        let typed = email
        let digits = code
        let keep = flow == .keep
        let result: String? = await withCheckedContinuation { done in
            if keep {
                AccountLink.shared.confirmLinkCode(email: typed, code: digits) { p in done.resume(returning: p) }
            } else {
                AccountLink.shared.confirmRecoveryCode(email: typed, code: digits) { p in done.resume(returning: p) }
            }
        }
        busy = false
        problem = result
        guard result == nil else { return }
        if keep {
            dismiss()
            onFinished()
        } else {
            recovered = true
        }
    }
}
