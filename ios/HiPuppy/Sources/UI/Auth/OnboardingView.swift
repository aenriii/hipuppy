import SwiftUI

private enum OnboardingStep {
    case welcome
    case ageGate
    case ageDeclined
    case terms
    case method
    case username
    case passwordInput
    case totpSetup
    case recovery
}

private enum SignupMethod {
    case passkey
    case password
    case apple
}

public struct OnboardingView: View {
    @Environment(\.hiPuppyColors) private var colors

    let authRepository: AuthRepository
    let onOpenSignIn: () -> Void
    let onOpenThemeSettings: () -> Void

    @State private var step: OnboardingStep = .welcome
    @State private var method: SignupMethod = .passkey
    @State private var termsAccepted: Bool = false
    @State private var showFullTerms: Bool = false

    @State private var username: String = ""
    @State private var email: String = ""
    @State private var password: String = ""
    @State private var confirmPassword: String = ""
    @State private var totpCode: String = ""
    @State private var copiedSecret: Bool = false

    @State private var pendingPassword: PendingPasswordSignup?
    @State private var pendingOAuthCeremony: String?
    @State private var recoveryCode: RecoveryCode?

    @State private var busy: Bool = false
    @State private var busyMessage: String?
    @State private var errorMessage: String?

    public init(
        authRepository: AuthRepository,
        onOpenSignIn: @escaping () -> Void,
        onOpenThemeSettings: @escaping () -> Void
    ) {
        self.authRepository = authRepository
        self.onOpenSignIn = onOpenSignIn
        self.onOpenThemeSettings = onOpenThemeSettings
    }

    public var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                switch step {
                case .welcome:
                    welcomeStep
                case .ageGate:
                    ageGateStep
                case .ageDeclined:
                    ageDeclinedStep
                case .terms:
                    termsStep
                case .method:
                    methodStep
                case .username:
                    usernameStep
                case .passwordInput:
                    passwordStep
                case .totpSetup:
                    totpStep
                case .recovery:
                    recoveryStep
                }
            }
            .padding(.horizontal, 24)
            .padding(.vertical, 16)
        }
        .background(colors.background.ignoresSafeArea())
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if step != .welcome && !busy {
                ToolbarItem(placement: .topBarLeading) {
                    Button {
                        goBack()
                    } label: {
                        Label(L10n.text("common.back"), systemImage: "chevron.left")
                    }
                }
            }
            if step == .welcome {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        onOpenThemeSettings()
                    } label: {
                        Image(systemName: "paintpalette.fill")
                    }
                    .accessibilityLabel(L10n.text("settings.theme"))
                }
            }
        }
        .alert(L10n.text("terms.title"), isPresented: $showFullTerms) {
            Button(L10n.text("common.close"), role: .cancel) {}
        } message: {
            Text([
                L10n.text("terms.point_consent"),
                L10n.text("terms.point_private"),
                L10n.text("terms.point_safe"),
                L10n.text("welcome.private"),
            ].joined(separator: "\n\n"))
        }
    }

    private func goBack() {
        errorMessage = nil
        switch step {
        case .welcome:
            break
        case .ageGate, .ageDeclined:
            step = .welcome
        case .terms:
            step = .ageGate
        case .method:
            step = .terms
        case .username:
            step = .method
        case .passwordInput:
            step = .username
        case .totpSetup:
            step = .passwordInput
        case .recovery:
            step = (method == .password) ? .totpSetup : .username
        }
    }

    // MARK: - Steps

    private var welcomeStep: some View {
        VStack(alignment: .leading, spacing: 18) {
            ZStack {
                RoundedRectangle(cornerRadius: 26, style: .continuous)
                    .fill(colors.primaryContainer)
                    .frame(width: 84, height: 84)
                Image(systemName: "pawprint.fill")
                    .font(.system(size: 40))
                    .foregroundStyle(colors.onPrimaryContainer)
            }
            .padding(.top, 12)

            Text(L10n.text("welcome.title"))
                .font(.largeTitle.bold())
                .foregroundStyle(colors.onBackground)

            Text(L10n.text("app.tagline"))
                .font(.headline)
                .foregroundStyle(colors.primary)

            Text(L10n.text("welcome.body"))
                .font(.body)
                .foregroundStyle(colors.onSurfaceVariant)

            HStack(alignment: .top, spacing: 12) {
                Image(systemName: "lock.fill")
                    .foregroundStyle(colors.primary)
                Text(L10n.text("welcome.private"))
                    .font(.subheadline)
                    .foregroundStyle(colors.onSurfaceVariant)
            }
            .themedCard()

            Spacer().frame(height: 8)

            GlassEffectContainer(spacing: 14) {
                VStack(spacing: 12) {
                    Button {
                        step = .ageGate
                    } label: {
                        Text(L10n.text("welcome.create"))
                            .font(.headline)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                    }
                    .buttonStyle(.glassProminent)

                    Button {
                        onOpenSignIn()
                    } label: {
                        Text(L10n.text("welcome.sign_in"))
                            .font(.headline)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                    }
                    .buttonStyle(.glass)
                }
            }
        }
    }

    private var ageGateStep: some View {
        VStack(alignment: .leading, spacing: 18) {
            Text(L10n.text("age.title"))
                .font(.largeTitle.bold())
                .foregroundStyle(colors.onBackground)

            Text(L10n.text("age.body"))
                .font(.body)
                .foregroundStyle(colors.onSurfaceVariant)

            Spacer().frame(height: 8)

            GlassEffectContainer(spacing: 14) {
                VStack(spacing: 12) {
                    Button {
                        step = .terms
                    } label: {
                        Text(L10n.text("age.confirm"))
                            .font(.headline)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                    }
                    .buttonStyle(.glassProminent)

                    Button {
                        step = .ageDeclined
                    } label: {
                        Text(L10n.text("age.decline"))
                            .font(.headline)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                    }
                    .buttonStyle(.glass)
                }
            }
        }
    }

    private var ageDeclinedStep: some View {
        Text(L10n.text("age.declined"))
            .font(.title3.weight(.semibold))
            .foregroundStyle(colors.onSurface)
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
            .padding(24)
            .themedCard()
    }

    private var termsStep: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text(L10n.text("terms.title"))
                .font(.largeTitle.bold())
                .foregroundStyle(colors.onBackground)

            termsPoint(symbol: "checkmark.seal.fill", text: L10n.text("terms.point_consent"))
            termsPoint(symbol: "lock.shield.fill", text: L10n.text("terms.point_private"))
            termsPoint(symbol: "hand.raised.fill", text: L10n.text("terms.point_safe"))

            Button(L10n.text("terms.read")) {
                showFullTerms = true
            }
            .font(.subheadline.weight(.semibold))

            Toggle(isOn: $termsAccepted) {
                Text(L10n.text("terms.accept"))
                    .font(.body)
                    .foregroundStyle(colors.onBackground)
            }
            .tint(colors.primary)
            .padding(.vertical, 4)

            Button {
                step = .method
            } label: {
                Text(L10n.text("common.continue"))
                    .font(.headline)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
            }
            .buttonStyle(.glassProminent)
            .disabled(!termsAccepted)
        }
    }

    private func termsPoint(symbol: String, text: String) -> some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: symbol)
                .font(.title3)
                .foregroundStyle(colors.primary)
            Text(text)
                .font(.body)
                .foregroundStyle(colors.onSurface)
        }
        .themedCard()
    }

    private var methodStep: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text(L10n.text("signup.method.title"))
                .font(.title.bold())
                .foregroundStyle(colors.onBackground)

            ErrorBanner(errorMessage)

            if busy {
                CuteProgressCard(busyMessage ?? L10n.text("common.loading"))
            } else {
                methodCard(
                    symbol: "person.badge.key.fill",
                    title: L10n.text("signup.method.passkey"),
                    subtitle: L10n.text("signup.method.passkey_hint"),
                    highlighted: true
                ) {
                    method = .passkey
                    step = .username
                }

                methodCard(
                    symbol: "envelope.fill",
                    title: L10n.text("signup.method.password"),
                    subtitle: L10n.text("signup.method.password_hint"),
                    highlighted: false
                ) {
                    method = .password
                    step = .username
                }

                // Sign in with Apple (Google / Discord hidden on iOS for now)
                Button {
                    Task { await runAppleSignUp() }
                } label: {
                    Label(L10n.text("signup.method.apple"), systemImage: "apple.logo")
                        .font(.headline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                }
                .buttonStyle(.glass)

                Text(L10n.text("signup.method.oauth_note"))
                    .font(.footnote)
                    .foregroundStyle(colors.onSurfaceVariant)
            }
        }
    }

    private func methodCard(
        symbol: String,
        title: String,
        subtitle: String,
        highlighted: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(spacing: 14) {
                Image(systemName: symbol)
                    .font(.title2)
                    .foregroundStyle(highlighted ? colors.onPrimaryContainer : colors.primary)
                    .frame(width: 36)
                VStack(alignment: .leading, spacing: 4) {
                    Text(title)
                        .font(.headline)
                        .foregroundStyle(highlighted ? colors.onPrimaryContainer : colors.onSurface)
                    Text(subtitle)
                        .font(.subheadline)
                        .foregroundStyle(highlighted ? colors.onPrimaryContainer.opacity(0.85) : colors.onSurfaceVariant)
                }
                Spacer()
                Image(systemName: "chevron.right")
                    .font(.footnote.weight(.bold))
                    .foregroundStyle(colors.onSurfaceVariant)
            }
            .themedCard(highlighted: highlighted)
        }
        .buttonStyle(.plain)
    }

    private var usernameStep: some View {
        let valid = RuleValidator.isValidUsername(username)
        let normalized = RuleValidator.normalizeUsername(username)

        return VStack(alignment: .leading, spacing: 16) {
            Text(L10n.text("username.title"))
                .font(.title.bold())
                .foregroundStyle(colors.onBackground)

            Text(L10n.text("username.body"))
                .font(.body)
                .foregroundStyle(colors.onSurfaceVariant)

            HStack(spacing: 4) {
                Text("@")
                    .font(.headline)
                    .foregroundStyle(colors.primary)
                TextField(L10n.text("username.label"), text: $username)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .onChange(of: username) { _, _ in errorMessage = nil }
            }
            .padding(14)
            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))
            .overlay(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .strokeBorder(!username.isEmpty && !valid ? colors.error : colors.outlineVariant, lineWidth: 1)
            )

            Text(L10n.text("username.rules"))
                .font(.footnote)
                .foregroundStyle(colors.onSurfaceVariant)

            ErrorBanner(errorMessage)

            Button {
                username = normalized
                errorMessage = nil
                switch method {
                case .password:
                    step = .passwordInput
                case .passkey, .apple:
                    recoveryCode = RecoveryCode.generate()
                    step = .recovery
                }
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

    private var passwordStep: some View {
        let tooShort = !password.isEmpty && password.count < 10
        let mismatch = !confirmPassword.isEmpty && password != confirmPassword
        let canSubmit = email.contains("@") && email.contains(".") && password.count >= 10 && password == confirmPassword

        return VStack(alignment: .leading, spacing: 16) {
            Text(L10n.text("password.title"))
                .font(.title.bold())
                .foregroundStyle(colors.onBackground)

            Text(L10n.text("password.never_sent"))
                .font(.subheadline)
                .foregroundStyle(colors.onSurfaceVariant)

            TextField(L10n.text("password.email"), text: $email)
                .keyboardType(.emailAddress)
                .textContentType(.emailAddress)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .padding(14)
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))

            SecureField(L10n.text("password.password"), text: $password)
                .textContentType(.newPassword)
                .padding(14)
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))

            if tooShort {
                Text(L10n.text("password.too_short"))
                    .font(.footnote)
                    .foregroundStyle(colors.error)
            }

            SecureField(L10n.text("password.confirm"), text: $confirmPassword)
                .textContentType(.newPassword)
                .padding(14)
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))

            if mismatch {
                Text(L10n.text("password.mismatch"))
                    .font(.footnote)
                    .foregroundStyle(colors.error)
            }

            ErrorBanner(errorMessage)

            if busy {
                CuteProgressCard(busyMessage ?? L10n.text("common.loading"))
            } else {
                Button {
                    Task { await startPasswordRegistration() }
                } label: {
                    Text(L10n.text("common.continue"))
                        .font(.headline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                }
                .buttonStyle(.glassProminent)
                .disabled(!canSubmit)
            }
        }
    }

    @ViewBuilder
    private var totpStep: some View {
        if let pending = pendingPassword {
            VStack(alignment: .leading, spacing: 16) {
                Text(L10n.text("totp.title"))
                    .font(.title.bold())
                    .foregroundStyle(colors.onBackground)

                Text(L10n.text("totp.body"))
                    .font(.body)
                    .foregroundStyle(colors.onSurfaceVariant)

                if let qr = QRCodeGenerator.generate(from: pending.totp.uri, size: 220) {
                    HStack {
                        Spacer()
                        Image(uiImage: qr)
                            .interpolation(.none)
                            .resizable()
                            .scaledToFit()
                            .frame(width: 200, height: 200)
                            .padding(14)
                            .background(RoundedRectangle(cornerRadius: 20, style: .continuous).fill(Color.white))
                        Spacer()
                    }
                }

                VStack(alignment: .leading, spacing: 8) {
                    Text(L10n.text("totp.manual"))
                        .font(.subheadline)
                        .foregroundStyle(colors.onSurfaceVariant)
                    Text(pending.totp.secret)
                        .font(.system(.callout, design: .monospaced).weight(.semibold))
                        .foregroundStyle(colors.onSurface)
                        .textSelection(.enabled)
                    Button {
                        DisplayHelpers.copyToClipboard(pending.totp.secret)
                        copiedSecret = true
                    } label: {
                        Label(
                            copiedSecret ? L10n.text("common.copied") : L10n.text("common.copy"),
                            systemImage: copiedSecret ? "checkmark" : "doc.on.doc"
                        )
                    }
                    .buttonStyle(.glass)
                }
                .themedCard()

                TextField(L10n.text("totp.code"), text: $totpCode)
                    .keyboardType(.numberPad)
                    .textContentType(.oneTimeCode)
                    .font(.system(.title3, design: .monospaced))
                    .padding(14)
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))
                    .onChange(of: totpCode) { _, newValue in
                        let digits = String(newValue.filter(\.isNumber).prefix(6))
                        if digits != newValue { totpCode = digits }
                        errorMessage = nil
                    }

                ErrorBanner(errorMessage)

                Button {
                    recoveryCode = RecoveryCode.generate()
                    step = .recovery
                } label: {
                    Text(L10n.text("common.continue"))
                        .font(.headline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                }
                .buttonStyle(.glassProminent)
                .disabled(totpCode.count != 6)
            }
        }
    }

    private var recoveryStep: some View {
        let rc = recoveryCode ?? RecoveryCode.generate()
        return RecoveryCodeStepView(
            displayCode: rc.display(),
            busy: busy,
            busyMessage: busyMessage,
            errorMessage: errorMessage,
            onConfirmed: {
                if recoveryCode == nil { recoveryCode = rc }
                Task { await finishSignup(recoveryCode: rc) }
            }
        )
    }

    // MARK: - Actions

    private func runAppleSignUp() async {
        busy = true
        busyMessage = L10n.text("common.loading")
        errorMessage = nil
        do {
            let idToken = try await AuthServices.shared.signInWithApple()
            let resp = try await authRepository.signInWithApple(idToken: idToken)
            busy = false
            busyMessage = nil
            if resp.status == "new_account", let ceremony = resp.ceremony {
                method = .apple
                pendingOAuthCeremony = ceremony
                step = .username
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

    private func startPasswordRegistration() async {
        busy = true
        busyMessage = L10n.text("common.loading")
        errorMessage = nil
        do {
            pendingPassword = try await authRepository.startPasswordSignup(email: email, password: password)
            busy = false
            busyMessage = nil
            step = .totpSetup
        } catch {
            busy = false
            busyMessage = nil
            errorMessage = ErrorMapper.message(for: error)
        }
    }

    private func finishSignup(recoveryCode rc: RecoveryCode) async {
        busy = true
        errorMessage = nil
        do {
            switch method {
            case .password:
                guard let pending = pendingPassword else {
                    busy = false
                    return
                }
                busyMessage = L10n.text("password.stretching")
                try await authRepository.finishPasswordSignup(
                    pending: pending,
                    username: username,
                    totpCode: totpCode,
                    recoveryCode: rc
                )

            case .passkey:
                busyMessage = L10n.text("pow.working")
                let ceremony = try await authRepository.startPasskeySignup(username: username)
                busyMessage = L10n.text("common.loading")
                let result = try await AuthServices.shared.createPasskey(serverOptions: ceremony.options)
                try await authRepository.finishPasskeySignup(
                    ceremony: ceremony.ceremony,
                    username: username,
                    result: result,
                    recoveryCode: rc
                )

            case .apple:
                guard let ceremony = pendingOAuthCeremony else {
                    busy = false
                    return
                }
                busyMessage = L10n.text("common.loading")
                try await authRepository.finishOAuthSignup(ceremony: ceremony, username: username, recoveryCode: rc)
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
