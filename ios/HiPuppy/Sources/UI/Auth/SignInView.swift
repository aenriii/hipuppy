import SwiftUI

private enum SignInTab: Hashable {
    case password
    case passkey
    case recovery
}

public struct SignInView: View {
    @Environment(\.hiPuppyColors) private var colors

    let authRepository: AuthRepository

    @State private var tab: SignInTab = .password
    @State private var username: String = ""
    @State private var email: String = ""
    @State private var password: String = ""
    @State private var totpCode: String = ""
    @State private var recoveryText: String = ""

    @State private var busy: Bool = false
    @State private var busyMessage: String?
    @State private var errorMessage: String?

    // If Sign in with Apple returns `new_account`, allow completing registration cleanly.
    @State private var pendingAppleCeremony: String?
    @State private var appleUsername: String = ""
    @State private var appleRecoveryCode: RecoveryCode?
    @State private var appleShowRecovery: Bool = false

    public init(authRepository: AuthRepository) {
        self.authRepository = authRepository
    }

    public var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                if let ceremony = pendingAppleCeremony {
                    appleNewAccountFlow(ceremony: ceremony)
                } else {
                    standardSignInBody
                }
            }
            .padding(.horizontal, 24)
            .padding(.vertical, 16)
        }
        .background(colors.background.ignoresSafeArea())
        .navigationTitle(L10n.text("signin.title"))
        .navigationBarTitleDisplayMode(.large)
    }

    private var standardSignInBody: some View {
        VStack(alignment: .leading, spacing: 16) {
            Picker("", selection: $tab) {
                Text(L10n.text("signup.method.password")).tag(SignInTab.password)
                Text(L10n.text("signup.method.passkey")).tag(SignInTab.passkey)
                Text(L10n.text("signin.recovery")).tag(SignInTab.recovery)
            }
            .pickerStyle(.segmented)
            .onChange(of: tab) { _, _ in errorMessage = nil }

            ErrorBanner(errorMessage)

            if busy {
                CuteProgressCard(busyMessage ?? L10n.text("common.loading"))
            } else {
                switch tab {
                case .password:
                    passwordFields
                case .passkey:
                    passkeyFields
                case .recovery:
                    recoveryFields
                }

                Divider()
                    .padding(.vertical, 4)

                Button {
                    Task { await signInWithApple() }
                } label: {
                    Label(L10n.text("signup.method.apple"), systemImage: "apple.logo")
                        .font(.headline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                }
                .buttonStyle(.glass)
            }
        }
    }

    private var passwordFields: some View {
        VStack(alignment: .leading, spacing: 14) {
            TextField(L10n.text("password.email"), text: $email)
                .keyboardType(.emailAddress)
                .textContentType(.emailAddress)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .padding(14)
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))

            SecureField(L10n.text("password.password"), text: $password)
                .textContentType(.password)
                .padding(14)
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))

            TextField(L10n.text("totp.code"), text: $totpCode)
                .keyboardType(.numberPad)
                .textContentType(.oneTimeCode)
                .font(.system(.body, design: .monospaced))
                .padding(14)
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))
                .onChange(of: totpCode) { _, val in
                    let digits = String(val.filter(\.isNumber).prefix(6))
                    if digits != val { totpCode = digits }
                    errorMessage = nil
                }

            Button {
                Task { await loginPassword() }
            } label: {
                Text(L10n.text("signin.password"))
                    .font(.headline)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
            }
            .buttonStyle(.glassProminent)
            .disabled(email.isEmpty || password.isEmpty || totpCode.count != 6)
        }
    }

    private var passkeyFields: some View {
        VStack(alignment: .leading, spacing: 14) {
            TextField(L10n.text("signin.username"), text: $username)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .padding(14)
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))

            Button {
                Task { await loginPasskey() }
            } label: {
                Label(L10n.text("signin.passkey"), systemImage: "person.badge.key.fill")
                    .font(.headline)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
            }
            .buttonStyle(.glassProminent)
            .disabled(username.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
    }

    private var recoveryFields: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(L10n.text("signin.recovery_title"))
                .font(.title3.bold())
                .foregroundStyle(colors.onBackground)

            Text(L10n.text("signin.recovery_body"))
                .font(.subheadline)
                .foregroundStyle(colors.onSurfaceVariant)

            TextField(L10n.text("signin.username"), text: $username)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .padding(14)
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))

            TextField(L10n.text("signin.recovery_code"), text: $recoveryText, axis: .vertical)
                .lineLimit(2...4)
                .textInputAutocapitalization(.characters)
                .autocorrectionDisabled()
                .font(.system(.body, design: .monospaced))
                .padding(14)
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))

            Button {
                Task { await loginRecovery() }
            } label: {
                Text(L10n.text("signin.recovery"))
                    .font(.headline)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
            }
            .buttonStyle(.glassProminent)
            .disabled(
                username.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ||
                recoveryText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            )
        }
    }

    @ViewBuilder
    private func appleNewAccountFlow(ceremony: String) -> some View {
        if appleShowRecovery, let rc = appleRecoveryCode {
            RecoveryCodeStepView(
                displayCode: rc.display(),
                busy: busy,
                busyMessage: busyMessage,
                errorMessage: errorMessage,
                onConfirmed: {
                    Task {
                        busy = true
                        busyMessage = L10n.text("common.loading")
                        errorMessage = nil
                        do {
                            try await authRepository.finishOAuthSignup(
                                ceremony: ceremony,
                                username: appleUsername,
                                recoveryCode: rc
                            )
                        } catch {
                            busy = false
                            busyMessage = nil
                            errorMessage = ErrorMapper.message(for: error)
                        }
                    }
                }
            )
        } else {
            let valid = RuleValidator.isValidUsername(appleUsername)
            VStack(alignment: .leading, spacing: 16) {
                Text(L10n.text("username.title"))
                    .font(.title.bold())
                Text(L10n.text("username.body"))
                    .font(.body)
                    .foregroundStyle(colors.onSurfaceVariant)

                HStack(spacing: 4) {
                    Text("@").font(.headline).foregroundStyle(colors.primary)
                    TextField(L10n.text("username.label"), text: $appleUsername)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                }
                .padding(14)
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))

                Text(L10n.text("username.rules"))
                    .font(.footnote)
                    .foregroundStyle(colors.onSurfaceVariant)

                ErrorBanner(errorMessage)

                Button {
                    appleUsername = RuleValidator.normalizeUsername(appleUsername)
                    appleRecoveryCode = RecoveryCode.generate()
                    appleShowRecovery = true
                } label: {
                    Text(L10n.text("common.continue"))
                        .font(.headline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                }
                .buttonStyle(.glassProminent)
                .disabled(!valid)
            }
        }
    }

    // MARK: - Actions

    private func loginPassword() async {
        busy = true
        busyMessage = L10n.text("password.stretching")
        errorMessage = nil
        do {
            try await authRepository.loginWithPassword(email: email, password: password, totpCode: totpCode)
        } catch {
            busy = false
            busyMessage = nil
            errorMessage = ErrorMapper.message(for: error)
        }
    }

    private func loginPasskey() async {
        busy = true
        busyMessage = L10n.text("common.loading")
        errorMessage = nil
        do {
            let start = try await authRepository.startPasskeyLogin(username: username)
            let result = try await AuthServices.shared.assertPasskey(serverOptions: start.options)
            try await authRepository.finishPasskeyLogin(ceremony: start.ceremony, username: username, result: result)
        } catch AuthFlowError.cancelled {
            busy = false
            busyMessage = nil
        } catch {
            busy = false
            busyMessage = nil
            errorMessage = ErrorMapper.message(for: error)
        }
    }

    private func loginRecovery() async {
        busy = true
        busyMessage = L10n.text("common.loading")
        errorMessage = nil
        do {
            try await authRepository.loginWithRecovery(username: username, recoveryCodeText: recoveryText)
        } catch {
            busy = false
            busyMessage = nil
            errorMessage = ErrorMapper.message(for: error)
        }
    }

    private func signInWithApple() async {
        busy = true
        busyMessage = L10n.text("common.loading")
        errorMessage = nil
        do {
            let idToken = try await AuthServices.shared.signInWithApple()
            let resp = try await authRepository.signInWithApple(idToken: idToken)
            busy = false
            busyMessage = nil
            if resp.status == "new_account", let ceremony = resp.ceremony {
                pendingAppleCeremony = ceremony
            }
        } catch AuthFlowError.cancelled {
            busy = false
            busyMessage = nil
        } catch {
            busy = false
            busyMessage = nil
            errorMessage = ErrorMapper.message(for: error)
        }
    }
}
