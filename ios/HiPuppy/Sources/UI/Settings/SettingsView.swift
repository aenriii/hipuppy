import SwiftUI
import UniformTypeIdentifiers

public struct JSONExportDocument: FileDocument {
    public static var readableContentTypes: [UTType] { [.json] }
    public var json: String

    public init(json: String = "") {
        self.json = json
    }

    public init(configuration: ReadConfiguration) throws {
        if let data = configuration.file.regularFileContents,
           let str = String(data: data, encoding: .utf8)
        {
            self.json = str
        } else {
            self.json = ""
        }
    }

    public func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: Data(json.utf8))
    }
}

public struct SettingsView: View {
    @Environment(\.hiPuppyColors) private var colors
    @Environment(\.colorScheme) private var systemColorScheme

    let themeStore: ThemeStore
    let isSignedInUnlocked: Bool
    let settingsRepository: SettingsRepository
    let authRepository: AuthRepository

    @State private var overview: AccountOverview?
    @State private var statusMessage: String?
    @State private var errorMessage: String?
    @State private var busy: Bool = false

    // Profile editor
    @State private var displayName: String = ""
    @State private var pronouns: String = ""
    @State private var bio: String = ""
    @State private var profileSpeciesKind: String = "puppy"
    @State private var profileCustomSpecies: String = ""
    @State private var newUsername: String = ""

    // Sheets & export
    @State private var showChangePassword: Bool = false
    @State private var rotatingRecoveryCode: RecoveryCode?
    @State private var showDeleteAccount: Bool = false
    @State private var exportJSON: String?
    @State private var showFileExporter: Bool = false

    public init(
        themeStore: ThemeStore,
        isSignedInUnlocked: Bool,
        settingsRepository: SettingsRepository,
        authRepository: AuthRepository
    ) {
        self.themeStore = themeStore
        self.isSignedInUnlocked = isSignedInUnlocked
        self.settingsRepository = settingsRepository
        self.authRepository = authRepository
    }

    public var body: some View {
        let activePack = themeStore.activePack(systemColorScheme: systemColorScheme)
        let activeAccent = themeStore.activeAccent(for: activePack)

        ScrollView {
            LazyVStack(alignment: .leading, spacing: 20) {
                ErrorBanner(errorMessage)
                StatusBanner(statusMessage)

                appearanceSection(activePack: activePack, activeAccent: activeAccent)

                if isSignedInUnlocked {
                    profileAndUsernameSection
                    securitySection
                    privacySection
                }

                aboutSection
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 16)
        }
        .background(colors.background.ignoresSafeArea())
        .navigationTitle(L10n.text("settings.title"))
        .navigationBarTitleDisplayMode(.large)
        .sheet(isPresented: $showChangePassword) {
            ChangePasswordSheet { newPw, signOutOthers in
                try await settingsRepository.changePassword(newPassword: newPw, signOutOthers: signOutOthers)
                showChangePassword = false
                statusMessage = L10n.text("settings.password_changed")
                await reloadAccount()
            }
            .presentationDetents([.medium])
        }
        .sheet(isPresented: Binding(
            get: { rotatingRecoveryCode != nil },
            set: { if !$0 { rotatingRecoveryCode = nil } }
        )) {
            if let rc = rotatingRecoveryCode {
                RotateRecoverySheet(newCode: rc) {
                    try await settingsRepository.rotateRecovery(newCode: rc)
                    rotatingRecoveryCode = nil
                    statusMessage = L10n.text("settings.recovery_rotated")
                }
            }
        }
        .sheet(isPresented: $showDeleteAccount) {
            DeleteAccountSheet(currentUsername: overview?.me.username ?? "delete") { confirm in
                try await settingsRepository.deleteAccount(confirmUsername: confirm)
                showDeleteAccount = false
            }
            .presentationDetents([.medium])
        }
        .fileExporter(
            isPresented: $showFileExporter,
            document: JSONExportDocument(json: exportJSON ?? ""),
            contentType: .json,
            defaultFilename: "hipuppy-export.json"
        ) { result in
            switch result {
            case .success:
                statusMessage = L10n.text("settings.export_saved")
            case .failure(let err):
                errorMessage = ErrorMapper.message(for: err)
            }
        }
        .task(id: isSignedInUnlocked) {
            if isSignedInUnlocked {
                await reloadAccount()
            }
        }
    }

    // MARK: - 1. Appearance

    private func appearanceSection(activePack: ThemePack?, activeAccent: String) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(L10n.text("settings.appearance"))
                .font(.headline)
                .foregroundStyle(colors.primary)

            // Follow system
            Button {
                themeStore.selectPack(nil)
            } label: {
                let selected = themeStore.selection.packId == nil
                HStack(spacing: 14) {
                    Image(systemName: "circle.lefthalf.filled")
                        .font(.title3)
                        .foregroundStyle(selected ? colors.onPrimaryContainer : colors.onSurfaceVariant)
                    Text(L10n.text("settings.theme_system"))
                        .font(.headline)
                        .foregroundStyle(selected ? colors.onPrimaryContainer : colors.onSurface)
                    Spacer()
                    if selected {
                        Image(systemName: "checkmark")
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(colors.onPrimaryContainer)
                    }
                }
                .themedCard(highlighted: selected, cornerRadius: 18)
            }
            .buttonStyle(.plain)

            // Available packs
            ForEach(themeStore.availablePacks) { pack in
                let selected = themeStore.selection.packId == pack.id
                let preview = (try? ThemeResolver.resolve(pack: pack, accent: pack.defaultAccent)) ?? .fallbackDark
                Button {
                    themeStore.selectPack(pack.id)
                } label: {
                    HStack(spacing: 14) {
                        ZStack {
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .fill(preview.background)
                                .frame(width: 44, height: 44)
                                .overlay(
                                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                                        .strokeBorder(preview.outlineVariant, lineWidth: 1)
                                )
                            HStack(spacing: 3) {
                                Circle().fill(preview.primary).frame(width: 12, height: 12)
                                Circle().fill(preview.secondary).frame(width: 12, height: 12)
                            }
                        }
                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 6) {
                                Text(pack.name)
                                    .font(.headline)
                                    .foregroundStyle(selected ? colors.onPrimaryContainer : colors.onSurface)
                                Image(systemName: pack.dark ? "moon.fill" : "sun.max.fill")
                                    .font(.caption)
                                    .foregroundStyle(selected ? colors.onPrimaryContainer.opacity(0.8) : colors.onSurfaceVariant)
                            }
                            Text("\(pack.author) · v\(pack.version)")
                                .font(.caption)
                                .foregroundStyle(selected ? colors.onPrimaryContainer.opacity(0.8) : colors.onSurfaceVariant)
                        }
                        Spacer()
                        if selected {
                            Image(systemName: "checkmark")
                                .font(.subheadline.weight(.bold))
                                .foregroundStyle(colors.onPrimaryContainer)
                        }
                    }
                    .themedCard(highlighted: selected, cornerRadius: 18)
                }
                .buttonStyle(.plain)
            }

            if let activePack {
                VStack(alignment: .leading, spacing: 12) {
                    Text(L10n.text("settings.accent"))
                        .font(.headline)
                        .foregroundStyle(colors.onSurface)

                    FlowLayout(spacing: 10) {
                        ForEach(activePack.accents, id: \.self) { accentName in
                            let swatch = (activePack.palette[accentName].flatMap { try? ThemeResolver.parseHexColor($0) })?.swiftUIColor ?? .gray
                            let isSelected = accentName == activeAccent
                            Button {
                                themeStore.selectAccent(accentName)
                            } label: {
                                HStack(spacing: 8) {
                                    ZStack {
                                        Circle()
                                            .fill(swatch)
                                            .frame(width: 22, height: 22)
                                        if isSelected {
                                            Image(systemName: "checkmark")
                                                .font(.caption2.weight(.bold))
                                                .foregroundStyle(colors.onPrimary)
                                        }
                                    }
                                    Text(accentName)
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(colors.onSurface)
                                }
                                .padding(.horizontal, 12)
                                .padding(.vertical, 8)
                                .background(
                                    Capsule().fill(isSelected ? colors.surfaceContainerHighest : colors.surfaceContainerLow)
                                )
                                .overlay(
                                    Capsule().strokeBorder(isSelected ? swatch : colors.outlineVariant.opacity(0.5), lineWidth: isSelected ? 2 : 0.75)
                                )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .themedCard()
            }
        }
    }

    // MARK: - 2. Profile & Username

    private var profileAndUsernameSection: some View {
        let currentUsername = overview?.me.username
        let canChangeUsername = RuleValidator.isValidUsername(newUsername)
            && RuleValidator.normalizeUsername(newUsername) != currentUsername

        return VStack(alignment: .leading, spacing: 14) {
            Text(L10n.text("settings.profile"))
                .font(.title3.bold())
                .foregroundStyle(colors.onSurface)

            settingsField(L10n.text("settings.display_name"), text: $displayName)
            settingsField(L10n.text("settings.pronouns"), text: $pronouns)
            VStack(alignment: .leading, spacing: 4) {
                Text(L10n.text("settings.bio"))
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(colors.onSurfaceVariant)
                TextField(L10n.text("settings.bio"), text: $bio, axis: .vertical)
                    .lineLimit(2...4)
                    .padding(12)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(colors.surfaceContainerHigh))
            }

            FlowLayout(spacing: 8) {
                ForEach(Species.builtinKinds + ["custom"], id: \.self) { kind in
                    let sp = kind == "custom" ? Species.custom(profileCustomSpecies) : Species(kind: kind)
                    SelectableChip(DisplayHelpers.speciesLabel(sp), selected: profileSpeciesKind == kind) {
                        profileSpeciesKind = kind
                    }
                }
            }
            if profileSpeciesKind == "custom" {
                settingsField(L10n.text("species.custom"), text: $profileCustomSpecies)
            }

            Button(L10n.text("common.save")) {
                Task {
                    errorMessage = nil
                    let sp = profileSpeciesKind == "custom"
                        ? Species.custom(profileCustomSpecies.trimmingCharacters(in: .whitespacesAndNewlines))
                        : Species(kind: profileSpeciesKind)
                    let payload = ProfilePayload(
                        v: 1,
                        displayName: displayName.trimmingCharacters(in: .whitespacesAndNewlines).nilIfEmpty,
                        pronouns: pronouns.trimmingCharacters(in: .whitespacesAndNewlines).nilIfEmpty,
                        species: sp,
                        bio: bio.trimmingCharacters(in: .whitespacesAndNewlines).nilIfEmpty,
                        avatar: overview?.profile.avatar
                    )
                    do {
                        try await settingsRepository.saveProfile(payload)
                        statusMessage = L10n.text("settings.profile_saved")
                    } catch {
                        errorMessage = ErrorMapper.message(for: error)
                    }
                }
            }
            .buttonStyle(.glassProminent)

            Divider().padding(.vertical, 4)

            Text(L10n.text("settings.username_change"))
                .font(.headline)
                .foregroundStyle(colors.onSurface)

            HStack(spacing: 4) {
                Text("@").font(.headline).foregroundStyle(colors.primary)
                TextField(L10n.text("settings.username"), text: $newUsername)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
            }
            .padding(12)
            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(colors.surfaceContainerHigh))

            Text(L10n.text("username.rules"))
                .font(.caption)
                .foregroundStyle(colors.onSurfaceVariant)

            Button(L10n.text("common.save")) {
                Task {
                    errorMessage = nil
                    do {
                        try await settingsRepository.updateUsername(newUsername)
                        statusMessage = L10n.text("settings.username_saved")
                        await reloadAccount()
                    } catch {
                        errorMessage = ErrorMapper.message(for: error)
                    }
                }
            }
            .buttonStyle(.glass)
            .disabled(!canChangeUsername)
        }
        .themedCard()
    }

    // MARK: - 3. Sign-in & Security

    private var securitySection: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(L10n.text("settings.security"))
                .font(.title3.bold())
                .foregroundStyle(colors.onSurface)

            Text(L10n.text("settings.passkeys"))
                .font(.headline)
            Text(L10n.text("settings.passkey_prf_note"))
                .font(.caption)
                .foregroundStyle(colors.onSurfaceVariant)

            let passkeys = overview?.passkeys ?? []
            if passkeys.isEmpty {
                Text(L10n.text("settings.passkey_empty"))
                    .font(.subheadline)
                    .foregroundStyle(colors.onSurfaceVariant)
            } else {
                ForEach(passkeys) { pk in
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("\(String(pk.credential.prefix(12)))…")
                                .font(.body.monospaced())
                                .foregroundStyle(colors.onSurface)
                            Text(DisplayHelpers.shortDate(pk.createdAt))
                                .font(.caption)
                                .foregroundStyle(colors.onSurfaceVariant)
                        }
                        Spacer()
                        Button(role: .destructive) {
                            Task {
                                errorMessage = nil
                                do {
                                    try await settingsRepository.removePasskey(id: pk.id)
                                    await reloadAccount()
                                } catch {
                                    errorMessage = ErrorMapper.message(for: error)
                                }
                            }
                        } label: {
                            Image(systemName: "trash")
                                .foregroundStyle(colors.error)
                        }
                        .buttonStyle(.glass)
                    }
                }
            }

            GlassEffectContainer(spacing: 10) {
                VStack(spacing: 10) {
                    Button {
                        Task { await addPasskey() }
                    } label: {
                        Label(L10n.text("settings.add_passkey"), systemImage: "person.badge.key.fill")
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 6)
                    }
                    .buttonStyle(.glass)

                    if overview?.me.login.password == true {
                        Button {
                            showChangePassword = true
                        } label: {
                            Label(L10n.text("settings.change_password"), systemImage: "key.fill")
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 6)
                        }
                        .buttonStyle(.glass)
                    }

                    Button {
                        rotatingRecoveryCode = RecoveryCode.generate()
                    } label: {
                        Label(L10n.text("recovery.rotate"), systemImage: "arrow.triangle.2.circlepath")
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 6)
                    }
                    .buttonStyle(.glass)
                }
            }

            Divider().padding(.vertical, 4)

            Text(L10n.text("settings.sessions"))
                .font(.headline)
            ForEach(overview?.sessions ?? []) { sess in
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(sess.current ? "\(sess.platform) · \(L10n.text("settings.this_device"))" : sess.platform)
                            .font(.body)
                            .foregroundStyle(colors.onSurface)
                        Text(DisplayHelpers.shortTimestamp(sess.lastSeenAt))
                            .font(.caption)
                            .foregroundStyle(colors.onSurfaceVariant)
                    }
                    Spacer()
                    if !sess.current {
                        Button(L10n.text("settings.sign_out_device")) {
                            Task {
                                do {
                                    try await settingsRepository.endSession(sessionId: sess.id)
                                    await reloadAccount()
                                } catch {
                                    errorMessage = ErrorMapper.message(for: error)
                                }
                            }
                        }
                        .font(.subheadline.weight(.semibold))
                    }
                }
            }
        }
        .themedCard()
    }

    // MARK: - 4. Privacy (Blocks, Export, Sign out, Delete)

    private var privacySection: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(L10n.text("settings.privacy"))
                .font(.title3.bold())
                .foregroundStyle(colors.onSurface)

            Text(L10n.text("block.list"))
                .font(.headline)
            let blocks = overview?.blocks ?? []
            if blocks.isEmpty {
                Text(L10n.text("settings.blocks_empty"))
                    .font(.subheadline)
                    .foregroundStyle(colors.onSurfaceVariant)
            } else {
                ForEach(blocks, id: \.self) { blockedUser in
                    HStack {
                        Text("@\(blockedUser)")
                            .font(.body)
                            .foregroundStyle(colors.onSurface)
                        Spacer()
                        Button(L10n.text("block.unblock")) {
                            Task {
                                do {
                                    try await settingsRepository.unblockUser(username: blockedUser)
                                    await reloadAccount()
                                } catch {
                                    errorMessage = ErrorMapper.message(for: error)
                                }
                            }
                        }
                        .font(.subheadline.weight(.semibold))
                    }
                }
            }

            Divider().padding(.vertical, 4)

            Text(L10n.text("settings.export_body"))
                .font(.subheadline)
                .foregroundStyle(colors.onSurfaceVariant)

            GlassEffectContainer(spacing: 10) {
                VStack(spacing: 10) {
                    Button {
                        Task { await prepareExport() }
                    } label: {
                        Label(L10n.text("settings.export"), systemImage: "square.and.arrow.down")
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 6)
                    }
                    .buttonStyle(.glass)
                    .disabled(busy)

                    if let exportJSON {
                        ShareLink(
                            item: exportJSON,
                            subject: Text(L10n.text("app.name")),
                            preview: SharePreview("hipuppy-export.json")
                        ) {
                            Label(L10n.text("settings.export"), systemImage: "square.and.arrow.up")
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 6)
                        }
                        .buttonStyle(.glass)
                    }

                    Button {
                        Task { await authRepository.signOut() }
                    } label: {
                        Label(L10n.text("settings.sign_out"), systemImage: "rectangle.portrait.and.arrow.right")
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 6)
                    }
                    .buttonStyle(.glass)

                    Button(role: .destructive) {
                        showDeleteAccount = true
                    } label: {
                        Label(L10n.text("settings.delete"), systemImage: "trash.fill")
                            .foregroundStyle(colors.error)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 6)
                    }
                    .buttonStyle(.glass)
                }
            }
        }
        .themedCard()
    }

    // MARK: - 5. About

    private var aboutSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(L10n.text("settings.about"))
                .font(.title3.bold())
                .foregroundStyle(colors.onSurface)
            Text(L10n.text("settings.source"))
                .font(.subheadline)
                .foregroundStyle(colors.onSurfaceVariant)
            Link(destination: AppConfig.agplSourceURL) {
                Label(AppConfig.agplSourceURL.absoluteString, systemImage: "arrow.up.right.square")
                    .font(.subheadline.weight(.semibold))
            }
            Text(L10n.settingsVersion(AppConfig.appVersion))
                .font(.footnote)
                .foregroundStyle(colors.onSurfaceVariant)
        }
        .themedCard()
    }

    private func settingsField(_ label: String, text: Binding<String>) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label)
                .font(.caption.weight(.semibold))
                .foregroundStyle(colors.onSurfaceVariant)
            TextField(label, text: text)
                .padding(12)
                .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(colors.surfaceContainerHigh))
        }
    }

    // MARK: - Actions

    private func reloadAccount() async {
        do {
            let data = try await settingsRepository.loadAccountOverview()
            overview = data
            displayName = data.profile.displayName ?? ""
            pronouns = data.profile.pronouns ?? ""
            bio = data.profile.bio ?? ""
            profileSpeciesKind = data.profile.species.kind
            profileCustomSpecies = data.profile.species.custom ?? ""
            newUsername = data.me.username ?? ""
        } catch {
            errorMessage = ErrorMapper.message(for: error)
        }
    }

    private func addPasskey() async {
        errorMessage = nil
        do {
            let cer = try await settingsRepository.startAddPasskey()
            let result = try await AuthServices.shared.createPasskey(serverOptions: cer.options)
            try await settingsRepository.finishAddPasskey(ceremony: cer.ceremony, result: result)
            statusMessage = L10n.text("settings.passkey_added")
            await reloadAccount()
        } catch AuthFlowError.cancelled {
            // user cancelled
        } catch {
            errorMessage = ErrorMapper.message(for: error)
        }
    }

    private func prepareExport() async {
        busy = true
        errorMessage = nil
        do {
            let json = try await settingsRepository.buildDecryptedExportJSON()
            exportJSON = json
            busy = false
            showFileExporter = true
        } catch {
            busy = false
            errorMessage = ErrorMapper.message(for: error)
        }
    }
}

private extension String {
    var nilIfEmpty: String? { isEmpty ? nil : self }
}

// MARK: - Settings Sub-Sheets

private struct ChangePasswordSheet: View {
    @Environment(\.hiPuppyColors) private var colors
    @Environment(\.dismiss) private var dismiss

    let onSubmit: (String, Bool) async throws -> Void

    @State private var pw: String = ""
    @State private var confirm: String = ""
    @State private var signOutOthers: Bool = true
    @State private var busy: Bool = false
    @State private var errorMessage: String?

    var body: some View {
        let tooShort = !pw.isEmpty && pw.count < 10
        let mismatch = !confirm.isEmpty && pw != confirm

        NavigationStack {
            VStack(alignment: .leading, spacing: 14) {
                if busy {
                    CuteProgressCard(L10n.text("password.stretching"))
                } else {
                    SecureField(L10n.text("settings.password_new"), text: $pw)
                        .textContentType(.newPassword)
                        .padding(14)
                        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))
                    if tooShort {
                        Text(L10n.text("password.too_short")).font(.footnote).foregroundStyle(colors.error)
                    }

                    SecureField(L10n.text("password.confirm"), text: $confirm)
                        .textContentType(.newPassword)
                        .padding(14)
                        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))
                    if mismatch {
                        Text(L10n.text("password.mismatch")).font(.footnote).foregroundStyle(colors.error)
                    }

                    Toggle(L10n.text("settings.password_sign_out_others"), isOn: $signOutOthers)
                        .tint(colors.primary)

                    ErrorBanner(errorMessage)

                    Spacer()

                    Button {
                        Task {
                            busy = true
                            errorMessage = nil
                            do {
                                try await onSubmit(pw, signOutOthers)
                            } catch {
                                busy = false
                                errorMessage = ErrorMapper.message(for: error)
                            }
                        }
                    } label: {
                        Text(L10n.text("common.save"))
                            .font(.headline)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                    }
                    .buttonStyle(.glassProminent)
                    .disabled(pw.count < 10 || pw != confirm)
                }
            }
            .padding(20)
            .background(colors.background.ignoresSafeArea())
            .navigationTitle(L10n.text("settings.change_password"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L10n.text("common.cancel")) { dismiss() }
                        .disabled(busy)
                }
            }
        }
    }
}

private struct RotateRecoverySheet: View {
    @Environment(\.hiPuppyColors) private var colors
    @Environment(\.dismiss) private var dismiss

    let newCode: RecoveryCode
    let onConfirm: () async throws -> Void

    @State private var busy: Bool = false
    @State private var errorMessage: String?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Text(L10n.text("recovery.rotate_body"))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(colors.error)

                    RecoveryCodeStepView(
                        title: L10n.text("settings.recovery_new_title"),
                        displayCode: newCode.display(),
                        busy: busy,
                        busyMessage: L10n.text("common.loading"),
                        errorMessage: errorMessage,
                        onConfirmed: {
                            Task {
                                busy = true
                                errorMessage = nil
                                do {
                                    try await onConfirm()
                                } catch {
                                    busy = false
                                    errorMessage = ErrorMapper.message(for: error)
                                }
                            }
                        }
                    )
                }
                .padding(20)
            }
            .background(colors.background.ignoresSafeArea())
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L10n.text("common.cancel")) { dismiss() }
                        .disabled(busy)
                }
            }
        }
    }
}

private struct DeleteAccountSheet: View {
    @Environment(\.hiPuppyColors) private var colors
    @Environment(\.dismiss) private var dismiss

    let currentUsername: String
    let onConfirm: (String) async throws -> Void

    @State private var confirmInput: String = ""
    @State private var busy: Bool = false
    @State private var errorMessage: String?

    var body: some View {
        let matches = RuleValidator.normalizeUsername(confirmInput) == currentUsername.lowercased()

        NavigationStack {
            VStack(alignment: .leading, spacing: 16) {
                Text(L10n.settingsDeleteBody(username: currentUsername))
                    .font(.body)
                    .foregroundStyle(colors.onSurface)

                HStack(spacing: 4) {
                    Text("@").font(.headline).foregroundStyle(colors.error)
                    TextField(L10n.text("username.label"), text: $confirmInput)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                }
                .padding(14)
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))

                ErrorBanner(errorMessage)

                Spacer()

                Button(role: .destructive) {
                    Task {
                        busy = true
                        errorMessage = nil
                        do {
                            try await onConfirm(confirmInput)
                        } catch {
                            busy = false
                            errorMessage = ErrorMapper.message(for: error)
                        }
                    }
                } label: {
                    Text(L10n.text("common.delete"))
                        .font(.headline)
                        .foregroundStyle(colors.onError)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                }
                .buttonStyle(.glassProminent)
                .tint(colors.error)
                .disabled(busy || !matches)
            }
            .padding(20)
            .background(colors.background.ignoresSafeArea())
            .navigationTitle(L10n.text("settings.delete"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L10n.text("common.cancel")) { dismiss() }
                        .disabled(busy)
                }
            }
        }
    }
}
