import SwiftUI

public struct HomeView: View {
    @Environment(\.hiPuppyColors) private var colors

    let homeRepository: HomeRepository
    let pushManager: PushManager
    let showPostRecoveryPrompt: Bool
    let onDismissPostRecovery: () -> Void
    let onOpenContext: (String) -> Void
    let onOpenRequests: (Bool) -> Void
    let onOpenSettings: () -> Void

    @State private var snapshot: HomeSnapshot?
    @State private var loading: Bool = true
    @State private var errorMessage: String?
    @State private var showSoloSheet: Bool = false
    @State private var creatingSolo: Bool = false

    public init(
        homeRepository: HomeRepository,
        pushManager: PushManager,
        showPostRecoveryPrompt: Bool,
        onDismissPostRecovery: @escaping () -> Void,
        onOpenContext: @escaping (String) -> Void,
        onOpenRequests: @escaping (Bool) -> Void,
        onOpenSettings: @escaping () -> Void
    ) {
        self.homeRepository = homeRepository
        self.pushManager = pushManager
        self.showPostRecoveryPrompt = showPostRecoveryPrompt
        self.onDismissPostRecovery = onDismissPostRecovery
        self.onOpenContext = onOpenContext
        self.onOpenRequests = onOpenRequests
        self.onOpenSettings = onOpenSettings
    }

    public var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 14) {
                if showPostRecoveryPrompt {
                    postRecoveryCard
                }

                ErrorBanner(errorMessage)

                ForEach(snapshot?.notices ?? []) { notice in
                    noticeCard(notice)
                }

                if let incoming = snapshot?.incomingRequestCount, incoming > 0 {
                    Button {
                        onOpenRequests(false)
                    } label: {
                        HStack(spacing: 12) {
                            Image(systemName: "envelope.badge.fill")
                                .font(.title3)
                                .foregroundStyle(colors.onSecondaryContainer)
                            Text(L10n.homeRequests(count: incoming))
                                .font(.headline)
                                .foregroundStyle(colors.onSecondaryContainer)
                            Spacer()
                            Image(systemName: "chevron.right")
                                .font(.footnote.weight(.bold))
                                .foregroundStyle(colors.onSecondaryContainer.opacity(0.7))
                        }
                        .padding(.horizontal, 18)
                        .padding(.vertical, 14)
                        .background(
                            RoundedRectangle(cornerRadius: 20, style: .continuous)
                                .fill(colors.secondaryContainer)
                        )
                    }
                    .buttonStyle(.plain)
                }

                if loading && snapshot == nullSnapshot {
                    ProgressView()
                        .tint(colors.primary)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 48)
                } else if let contexts = snapshot?.contexts, contexts.isEmpty {
                    emptyStateCard
                } else {
                    ForEach(snapshot?.contexts ?? []) { item in
                        Button {
                            onOpenContext(item.context.id)
                        } label: {
                            HomeContextCard(item: item)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .padding(.horizontal, 20)
            .padding(.top, 12)
            .padding(.bottom, 96)
        }
        .background(colors.background.ignoresSafeArea())
        .refreshable {
            await reload()
        }
        .overlay(alignment: .bottomTrailing) {
            GlassEffectContainer(spacing: 12) {
                Menu {
                    Button {
                        onOpenRequests(true)
                    } label: {
                        Label(L10n.text("home.new_request"), systemImage: "person.badge.plus")
                    }
                    Button {
                        showSoloSheet = true
                    } label: {
                        Label(L10n.text("home.new_solo"), systemImage: "figure.mind.and.body")
                    }
                } label: {
                    Image(systemName: "plus")
                        .font(.title2.weight(.semibold))
                        .frame(width: 56, height: 56)
                }
                .buttonStyle(.glassProminent)
                .buttonBorderShape(.circle)
                .accessibilityLabel(L10n.text("home.new_request"))
            }
            .padding(20)
        }
        .navigationTitle(L10n.text("home.title"))
        .navigationBarTitleDisplayMode(.large)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                Button {
                    onOpenRequests(false)
                } label: {
                    ZStack(alignment: .topTrailing) {
                        Image(systemName: "tray.fill")
                        if (snapshot?.incomingRequestCount ?? 0) > 0 {
                            Circle()
                                .fill(colors.error)
                                .frame(width: 9, height: 9)
                                .offset(x: 4, y: -3)
                        }
                    }
                }
                .accessibilityLabel(L10n.text("request.inbox_title"))

                Button {
                    onOpenSettings()
                } label: {
                    Image(systemName: "gearshape.fill")
                }
                .accessibilityLabel(L10n.text("settings.title"))
            }
        }
        .sheet(isPresented: $showSoloSheet) {
            soloSheet
                .presentationDetents([.medium])
        }
        .task {
            await reload()
        }
        .onChange(of: pushManager.lastSyncPing) { _, _ in
            Task { await reload() }
        }
    }

    private var nullSnapshot: HomeSnapshot? { nil }

    private var postRecoveryCard: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(L10n.text("signin.post_recovery_title"))
                .font(.headline)
                .foregroundStyle(colors.onPrimaryContainer)
            Text(L10n.text("signin.post_recovery_body"))
                .font(.subheadline)
                .foregroundStyle(colors.onPrimaryContainer.opacity(0.9))
            HStack(spacing: 10) {
                Button(L10n.text("settings.security")) {
                    onDismissPostRecovery()
                    onOpenSettings()
                }
                .buttonStyle(.glassProminent)

                Button(L10n.text("signin.skip")) {
                    onDismissPostRecovery()
                }
                .buttonStyle(.glass)
            }
        }
        .themedCard(highlighted: true)
    }

    private func noticeCard(_ notice: NoticeOut) -> some View {
        HStack(spacing: 12) {
            Text(notice.kind == "partner_left" ? L10n.text("leave.partner_left") : notice.kind)
                .font(.subheadline)
                .foregroundStyle(colors.onSurface)
                .frame(maxWidth: .infinity, alignment: .leading)

            Button {
                Task {
                    _ = try? await homeRepository.dismissNotice(id: notice.id)
                    await reload()
                }
            } label: {
                Image(systemName: "xmark")
                    .font(.footnote.weight(.bold))
            }
            .buttonStyle(.glass)
            .accessibilityLabel(L10n.text("common.close"))
        }
        .themedCard(cornerRadius: 18)
    }

    private var emptyStateCard: some View {
        VStack(spacing: 14) {
            ZStack {
                RoundedRectangle(cornerRadius: 20, style: .continuous)
                    .fill(colors.secondaryContainer)
                    .frame(width: 64, height: 64)
                Image(systemName: "pawprint.fill")
                    .font(.title)
                    .foregroundStyle(colors.onSecondaryContainer)
            }
            Text(L10n.text("home.empty_title"))
                .font(.title2.bold())
                .foregroundStyle(colors.onSurface)
                .multilineTextAlignment(.center)
            Text(L10n.text("home.empty_body"))
                .font(.body)
                .foregroundStyle(colors.onSurfaceVariant)
                .multilineTextAlignment(.center)

            GlassEffectContainer(spacing: 12) {
                VStack(spacing: 10) {
                    Button {
                        onOpenRequests(true)
                    } label: {
                        Text(L10n.text("home.new_request"))
                            .font(.headline)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 8)
                    }
                    .buttonStyle(.glassProminent)

                    Button {
                        showSoloSheet = true
                    } label: {
                        Text(L10n.text("home.new_solo"))
                            .font(.headline)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 8)
                    }
                    .buttonStyle(.glass)
                }
            }
            .padding(.top, 4)
        }
        .padding(24)
        .frame(maxWidth: .infinity)
        .themedCard(cornerRadius: 28)
    }

    private var soloSheet: some View {
        NavigationStack {
            VStack(spacing: 20) {
                ZStack {
                    RoundedRectangle(cornerRadius: 22, style: .continuous)
                        .fill(colors.tertiaryContainer)
                        .frame(width: 72, height: 72)
                    Image(systemName: "figure.mind.and.body")
                        .font(.largeTitle)
                        .foregroundStyle(colors.onTertiaryContainer)
                }
                Text(L10n.text("solo.title"))
                    .font(.title2.bold())
                    .foregroundStyle(colors.onBackground)
                Text(L10n.text("solo.body"))
                    .font(.body)
                    .foregroundStyle(colors.onSurfaceVariant)
                    .multilineTextAlignment(.center)

                Spacer()

                if creatingSolo {
                    ProgressView().tint(colors.primary)
                } else {
                    Button {
                        Task { await createSolo() }
                    } label: {
                        Text(L10n.text("solo.start"))
                            .font(.headline)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                    }
                    .buttonStyle(.glassProminent)
                }
            }
            .padding(24)
            .background(colors.background.ignoresSafeArea())
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L10n.text("common.cancel")) {
                        showSoloSheet = false
                    }
                    .disabled(creatingSolo)
                }
            }
        }
    }

    private func reload() async {
        loading = true
        errorMessage = nil
        do {
            snapshot = try await homeRepository.loadHome()
            loading = false
        } catch {
            loading = false
            errorMessage = ErrorMapper.message(for: error)
        }
    }

    private func createSolo() async {
        creatingSolo = true
        do {
            let created = try await homeRepository.createSolo()
            creatingSolo = false
            showSoloSheet = false
            onOpenContext(created.id)
        } catch {
            creatingSolo = false
            showSoloSheet = false
            errorMessage = ErrorMapper.message(for: error)
        }
    }
}

private struct HomeContextCard: View {
    @Environment(\.hiPuppyColors) private var colors
    let item: HomeContextItem

    var body: some View {
        let ctx = item.context
        let title = ctx.isSolo
            ? L10n.text("solo.title")
            : "@\(ctx.partner?.username ?? "?")"
        let roleLabel: String = switch ctx.role {
        case "dom": L10n.text("home.role_dom")
        case "sub": L10n.text("home.role_sub")
        default: L10n.text("home.role_solo")
        }

        HStack(spacing: 14) {
            ZStack {
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .fill(colors.primaryContainer)
                    .frame(width: 52, height: 52)
                Image(systemName: ctx.isSolo ? "figure.mind.and.body" : "pawprint.fill")
                    .font(.title3)
                    .foregroundStyle(colors.onPrimaryContainer)
            }

            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 8) {
                    Text(title)
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(colors.onSurface)
                    if ctx.isPaused {
                        Label(L10n.text("home.paused"), systemImage: "pause.circle.fill")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(colors.onWarning)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 3)
                            .background(Capsule().fill(colors.warning))
                    }
                }
                Text(roleLabel)
                    .font(.subheadline)
                    .foregroundStyle(colors.onSurfaceVariant)
                Text(DisplayHelpers.formatBalance(ctx.balance, meta: item.meta))
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(colors.points)
            }
            Spacer()
            Image(systemName: "chevron.right")
                .font(.footnote.weight(.bold))
                .foregroundStyle(colors.onSurfaceVariant)
        }
        .themedCard()
    }
}
