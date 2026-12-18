import SwiftUI

public struct UnlockView: View {
    @Environment(\.hiPuppyColors) private var colors

    let username: String?
    let authRepository: AuthRepository

    @State private var recoveryText: String = ""
    @State private var busy: Bool = false
    @State private var errorMessage: String?

    public init(username: String?, authRepository: AuthRepository) {
        self.username = username
        self.authRepository = authRepository
    }

    public var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                if let username, !username.isEmpty {
                    Text("@\(username)")
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(colors.primary)
                }

                Text(L10n.text("unlock.body"))
                    .font(.body)
                    .foregroundStyle(colors.onSurfaceVariant)

                ErrorBanner(errorMessage)

                if busy {
                    CuteProgressCard(L10n.text("common.loading"))
                } else {
                    TextField(L10n.text("signin.recovery_code"), text: $recoveryText, axis: .vertical)
                        .lineLimit(2...4)
                        .textInputAutocapitalization(.characters)
                        .autocorrectionDisabled()
                        .font(.system(.body, design: .monospaced))
                        .padding(14)
                        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))
                        .onChange(of: recoveryText) { _, _ in errorMessage = nil }

                    GlassEffectContainer(spacing: 12) {
                        VStack(spacing: 12) {
                            Button {
                                Task { await unlockRecovery() }
                            } label: {
                                Text(L10n.text("unlock.with_recovery"))
                                    .font(.headline)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 10)
                            }
                            .buttonStyle(.glassProminent)
                            .disabled(recoveryText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)

                            if let username, !username.isEmpty {
                                Button {
                                    Task { await unlockPasskey(username: username) }
                                } label: {
                                    Label(L10n.text("unlock.with_passkey"), systemImage: "person.badge.key.fill")
                                        .font(.headline)
                                        .frame(maxWidth: .infinity)
                                        .padding(.vertical, 10)
                                }
                                .buttonStyle(.glass)
                            }
                        }
                    }

                    Button(role: .destructive) {
                        Task { await authRepository.signOut() }
                    } label: {
                        Text(L10n.text("settings.sign_out"))
                            .frame(maxWidth: .infinity)
                    }
                    .padding(.top, 12)
                }
            }
            .padding(.horizontal, 24)
            .padding(.vertical, 16)
        }
        .background(colors.background.ignoresSafeArea())
        .navigationTitle(L10n.text("unlock.title"))
        .navigationBarTitleDisplayMode(.large)
    }

    private func unlockRecovery() async {
        busy = true
        errorMessage = nil
        do {
            try await authRepository.unlockWithRecovery(recoveryCodeText: recoveryText)
        } catch {
            busy = false
            errorMessage = ErrorMapper.message(for: error)
        }
    }

    private func unlockPasskey(username: String) async {
        busy = true
        errorMessage = nil
        do {
            let start = try await authRepository.startPasskeyLogin(username: username)
            let result = try await AuthServices.shared.assertPasskey(serverOptions: start.options)
            try await authRepository.unlockWithPasskeyResult(result)
        } catch AuthFlowError.cancelled {
            busy = false
        } catch {
            busy = false
            errorMessage = ErrorMapper.message(for: error)
        }
    }
}
