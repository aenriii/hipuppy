import SwiftUI

public struct RequestsView: View {
    @Environment(\.hiPuppyColors) private var colors

    let homeRepository: HomeRepository
    let pushManager: PushManager
    let onContextCreated: (String) -> Void

    @State private var selectedTab: Int
    @State private var requests: [DecryptedRequest] = []
    @State private var loadingInbox: Bool = true
    @State private var errorMessage: String?
    @State private var infoMessage: String?
    @State private var blockTarget: String?

    // Send tab
    @State private var queryUsername: String = ""
    @State private var foundPerson: PersonOut?
    @State private var notFoundUsername: String?
    @State private var selectedRole: String = "dom"
    @State private var note: String = ""
    @State private var busySend: Bool = false

    public init(
        homeRepository: HomeRepository,
        pushManager: PushManager,
        startOnSend: Bool,
        onContextCreated: @escaping (String) -> Void
    ) {
        self.homeRepository = homeRepository
        self.pushManager = pushManager
        self.onContextCreated = onContextCreated
        self._selectedTab = State(initialValue: startOnSend ? 1 : 0)
    }

    public var body: some View {
        VStack(spacing: 0) {
            Picker("", selection: $selectedTab) {
                Text(L10n.text("request.tab_inbox")).tag(0)
                Text(L10n.text("request.tab_send")).tag(1)
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, 20)
            .padding(.vertical, 10)
            .onChange(of: selectedTab) { _, _ in
                errorMessage = nil
                infoMessage = nil
            }

            if selectedTab == 0 {
                inboxTab
            } else {
                sendTab
            }
        }
        .background(colors.background.ignoresSafeArea())
        .navigationTitle(selectedTab == 0 ? L10n.text("request.inbox_title") : L10n.text("request.title"))
        .navigationBarTitleDisplayMode(.inline)
        .alert(
            L10n.blockTitle(username: blockTarget ?? ""),
            isPresented: Binding(
                get: { blockTarget != nil },
                set: { if !$0 { blockTarget = nil } }
            )
        ) {
            Button(L10n.text("block.confirm"), role: .destructive) {
                if let target = blockTarget {
                    blockTarget = nil
                    Task {
                        do {
                            try await homeRepository.blockUser(username: target)
                            await reloadInbox()
                        } catch {
                            errorMessage = ErrorMapper.message(for: error)
                        }
                    }
                }
            }
            Button(L10n.text("common.cancel"), role: .cancel) {
                blockTarget = nil
            }
        } message: {
            Text(L10n.text("block.body"))
        }
        .task {
            await reloadInbox()
        }
        .onChange(of: pushManager.lastSyncPing) { _, _ in
            Task { await reloadInbox() }
        }
    }

    private var inboxTab: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 12) {
                ErrorBanner(errorMessage)

                if loadingInbox && requests.isEmpty {
                    ProgressView()
                        .tint(colors.primary)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 40)
                } else if requests.isEmpty {
                    Text(L10n.text("request.empty"))
                        .font(.body)
                        .foregroundStyle(colors.onSurfaceVariant)
                        .themedCard()
                } else {
                    ForEach(requests) { req in
                        requestCard(req)
                    }
                }
            }
            .padding(20)
        }
        .refreshable {
            await reloadInbox()
        }
    }

    private func requestCard(_ req: DecryptedRequest) -> some View {
        let isIncoming = req.raw.direction == "incoming"
        let otherName = (isIncoming ? req.raw.fromUsername : req.raw.toUsername) ?? "?"
        let headline: String = if isIncoming {
            req.raw.fromRole == "dom"
                ? L10n.requestIncomingDom(otherName)
                : L10n.requestIncomingSub(otherName)
        } else {
            L10n.requestOutgoing(otherName)
        }

        return VStack(alignment: .leading, spacing: 12) {
            Text(headline)
                .font(.headline)
                .foregroundStyle(colors.onSurface)

            if let msg = req.message, !msg.isEmpty {
                Text(msg)
                    .font(.subheadline)
                    .foregroundStyle(colors.onSurface)
                    .padding(12)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .fill(colors.surfaceContainerHigh)
                    )
            }

            GlassEffectContainer(spacing: 10) {
                HStack(spacing: 10) {
                    if isIncoming {
                        Button(L10n.text("request.accept")) {
                            Task {
                                errorMessage = nil
                                do {
                                    let ctx = try await homeRepository.acceptRequest(req.raw)
                                    onContextCreated(ctx.id)
                                } catch {
                                    errorMessage = ErrorMapper.message(for: error)
                                }
                            }
                        }
                        .buttonStyle(.glassProminent)

                        Button(L10n.text("request.deny")) {
                            Task {
                                do {
                                    try await homeRepository.denyRequest(id: req.raw.id)
                                    await reloadInbox()
                                } catch {
                                    errorMessage = ErrorMapper.message(for: error)
                                }
                            }
                        }
                        .buttonStyle(.glass)

                        Spacer()

                        Button {
                            blockTarget = otherName
                        } label: {
                            Image(systemName: "hand.raised.slash.fill")
                                .foregroundStyle(colors.error)
                        }
                        .buttonStyle(.glass)
                        .accessibilityLabel(L10n.requestBlock(otherName))
                    } else {
                        Button(L10n.text("request.cancel")) {
                            Task {
                                do {
                                    try await homeRepository.cancelRequest(id: req.raw.id)
                                    await reloadInbox()
                                } catch {
                                    errorMessage = ErrorMapper.message(for: error)
                                }
                            }
                        }
                        .buttonStyle(.glass)
                    }
                }
            }
        }
        .themedCard()
    }

    private var sendTab: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                ErrorBanner(errorMessage)
                StatusBanner(infoMessage)

                HStack(spacing: 10) {
                    HStack(spacing: 4) {
                        Text("@").font(.headline).foregroundStyle(colors.primary)
                        TextField(L10n.text("request.username"), text: $queryUsername)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .onChange(of: queryUsername) { _, _ in
                                foundPerson = nil
                                notFoundUsername = nil
                                errorMessage = nil
                            }
                    }
                    .padding(14)
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))

                    Button {
                        Task { await lookup() }
                    } label: {
                        Label(L10n.text("request.lookup"), systemImage: "magnifyingglass")
                    }
                    .buttonStyle(.glassProminent)
                    .disabled(queryUsername.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || busySend)
                }

                if let missing = notFoundUsername {
                    Text(L10n.requestNotFound(missing))
                        .font(.subheadline)
                        .foregroundStyle(colors.error)
                }

                if let person = foundPerson {
                    Text(L10n.requestFound(person.username))
                        .font(.headline)
                        .foregroundStyle(colors.onSecondaryContainer)
                        .padding(14)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(colors.secondaryContainer))

                    Text(L10n.text("request.role_question"))
                        .font(.headline)
                        .foregroundStyle(colors.onBackground)

                    roleChoiceCard(
                        title: L10n.text("request.role_dom"),
                        hint: L10n.text("request.role_dom_hint"),
                        selected: selectedRole == "dom"
                    ) { selectedRole = "dom" }

                    roleChoiceCard(
                        title: L10n.text("request.role_sub"),
                        hint: L10n.text("request.role_sub_hint"),
                        selected: selectedRole == "sub"
                    ) { selectedRole = "sub" }

                    VStack(alignment: .leading, spacing: 6) {
                        Text(L10n.text("request.message"))
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(colors.onBackground)
                        TextField(L10n.text("request.message"), text: $note, axis: .vertical)
                            .lineLimit(2...4)
                            .padding(14)
                            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(colors.surfaceContainerHigh))
                        Text(L10n.text("request.message_hint"))
                            .font(.footnote)
                            .foregroundStyle(colors.onSurfaceVariant)
                    }

                    Button {
                        Task { await sendRequest(to: person) }
                    } label: {
                        Text(L10n.text("request.send"))
                            .font(.headline)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                    }
                    .buttonStyle(.glassProminent)
                    .disabled(busySend)
                }
            }
            .padding(20)
        }
    }

    private func roleChoiceCard(title: String, hint: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 4) {
                Text(title)
                    .font(.headline)
                    .foregroundStyle(selected ? colors.onPrimaryContainer : colors.onSurface)
                Text(hint)
                    .font(.subheadline)
                    .foregroundStyle(selected ? colors.onPrimaryContainer.opacity(0.85) : colors.onSurfaceVariant)
            }
            .themedCard(highlighted: selected)
        }
        .buttonStyle(.plain)
    }

    private func reloadInbox() async {
        loadingInbox = true
        errorMessage = nil
        do {
            requests = try await homeRepository.loadRequests()
            loadingInbox = false
        } catch {
            loadingInbox = false
            errorMessage = ErrorMapper.message(for: error)
        }
    }

    private func lookup() async {
        let normalized = RuleValidator.normalizeUsername(queryUsername)
        busySend = true
        errorMessage = nil
        notFoundUsername = nil
        foundPerson = nil
        do {
            foundPerson = try await homeRepository.lookupUser(username: normalized)
            busySend = false
        } catch let apiErr as ApiError where apiErr.status == 404 {
            busySend = false
            notFoundUsername = normalized
        } catch {
            busySend = false
            errorMessage = ErrorMapper.message(for: error)
        }
    }

    private func sendRequest(to person: PersonOut) async {
        busySend = true
        errorMessage = nil
        do {
            _ = try await homeRepository.sendRequest(partner: person, role: selectedRole, message: note)
            busySend = false
            infoMessage = L10n.requestSent(person.username)
            foundPerson = nil
            queryUsername = ""
            note = ""
            await reloadInbox()
        } catch {
            busySend = false
            errorMessage = ErrorMapper.message(for: error)
        }
    }
}
