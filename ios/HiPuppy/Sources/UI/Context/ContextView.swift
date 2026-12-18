import SwiftUI

private enum ContextTab: Hashable {
    case tasks
    case treats
    case history
    case us
}

public struct ContextView: View {
    @Environment(\.hiPuppyColors) private var colors

    let contextId: String
    let contextRepository: ContextRepository
    let pushManager: PushManager
    let myAccountId: String?
    let onLeftContext: () -> Void

    @State private var selectedTab: ContextTab = .tasks
    @State private var snapshot: ContextSnapshot?
    @State private var loading: Bool = true
    @State private var errorMessage: String?

    // Modals & sheets
    @State private var claimTarget: DecryptedAction?
    @State private var praisePoints: Int?
    @State private var creatingAction: Bool = false
    @State private var editingAction: DecryptedAction?
    @State private var historyAction: DecryptedAction?
    @State private var creatingReward: Bool = false
    @State private var editingReward: DecryptedReward?
    @State private var redeemTarget: DecryptedReward?
    @State private var redeemNote: String = ""
    @State private var voidTarget: DecryptedCompletion?
    @State private var voidReason: String = ""
    @State private var declineTarget: DecryptedRedemption?
    @State private var declineReason: String = ""
    @State private var showManualPoints: Bool = false
    @State private var viewingPhoto: BlobRef?

    public init(
        contextId: String,
        contextRepository: ContextRepository,
        pushManager: PushManager,
        myAccountId: String?,
        onLeftContext: @escaping () -> Void
    ) {
        self.contextId = contextId
        self.contextRepository = contextRepository
        self.pushManager = pushManager
        self.myAccountId = myAccountId
        self.onLeftContext = onLeftContext
    }

    public var body: some View {
        VStack(spacing: 0) {
            if let snap = snapshot {
                if snap.context.isPaused {
                    HStack(spacing: 8) {
                        Image(systemName: "pause.circle.fill")
                        Text(L10n.text("context.paused_banner"))
                            .font(.subheadline)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .foregroundStyle(colors.onWarning)
                    .padding(.horizontal, 18)
                    .padding(.vertical, 10)
                    .background(colors.warning)
                }

                if let err = errorMessage {
                    ErrorBanner(err)
                        .padding(.horizontal, 20)
                        .padding(.top, 8)
                }

                TabView(selection: $selectedTab) {
                    Tab(L10n.text("context.tab_tasks"), systemImage: "checkmark.circle", value: ContextTab.tasks) {
                        TasksTabView(
                            snapshot: snap,
                            onRefresh: { await reload() },
                            onClaim: { claimTarget = $0 },
                            onEdit: { editingAction = $0 },
                            onViewHistory: { historyAction = $0 },
                            onVoid: {
                                voidReason = ""
                                voidTarget = $0
                            },
                            onViewPhoto: { viewingPhoto = $0 }
                        )
                    }

                    Tab(L10n.text("context.tab_treats"), systemImage: "gift", value: ContextTab.treats) {
                        TreatsTabView(
                            snapshot: snap,
                            onRefresh: { await reload() },
                            onClaim: {
                                redeemNote = ""
                                redeemTarget = $0
                            },
                            onEdit: { editingReward = $0 },
                            onFulfill: { red in
                                Task {
                                    do {
                                        try await contextRepository.fulfillRedemption(contextId: snap.context.id, redemptionId: red.raw.id)
                                        await reload()
                                    } catch {
                                        errorMessage = ErrorMapper.message(for: error)
                                    }
                                }
                            },
                            onDecline: {
                                declineReason = ""
                                declineTarget = $0
                            }
                        )
                    }

                    Tab(L10n.text("context.tab_history"), systemImage: "clock.arrow.trianglehead.counterclockwise.rotate.90", value: ContextTab.history) {
                        HistoryTabView(
                            snapshot: snap,
                            onRefresh: { await reload() },
                            onViewPhoto: { viewingPhoto = $0 },
                            onVoid: {
                                voidReason = ""
                                voidTarget = $0
                            }
                        )
                    }

                    Tab(L10n.text("context.tab_us"), systemImage: "heart", value: ContextTab.us) {
                        ContextUsTabView(
                            snapshot: snap,
                            contextRepository: contextRepository,
                            myAccountId: myAccountId,
                            onReload: { await reload() },
                            onLeftContext: onLeftContext
                        )
                    }
                }
            } else if loading {
                Spacer()
                ProgressView().tint(colors.primary)
                Spacer()
            } else {
                Spacer()
                ErrorBanner(errorMessage)
                    .padding(24)
                Button(L10n.text("common.retry")) {
                    Task { await reload() }
                }
                .buttonStyle(.glassProminent)
                Spacer()
            }
        }
        .background(colors.background.ignoresSafeArea())
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                VStack(spacing: 1) {
                    Text(navTitle)
                        .font(.headline)
                        .foregroundStyle(colors.onBackground)
                    if let snap = snapshot {
                        Text(DisplayHelpers.formatBalance(snap.context.balance, meta: snap.meta))
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(colors.points)
                    }
                }
            }
            ToolbarItemGroup(placement: .topBarTrailing) {
                if let ctx = snapshot?.context, ctx.isDom {
                    if selectedTab == .tasks {
                        Button {
                            creatingAction = true
                        } label: {
                            Image(systemName: "plus")
                        }
                        .accessibilityLabel(L10n.text("action.new"))
                    } else if selectedTab == .treats {
                        Button {
                            creatingReward = true
                        } label: {
                            Image(systemName: "plus")
                        }
                        .accessibilityLabel(L10n.text("reward.new"))
                    }
                    if !ctx.isPaused {
                        Button {
                            showManualPoints = true
                        } label: {
                            Image(systemName: "plus.forwardslash.minus")
                        }
                        .accessibilityLabel(L10n.text("context.adjust_points"))
                    }
                }
                Button {
                    Task { await reload() }
                } label: {
                    Image(systemName: "arrow.clockwise")
                }
                .accessibilityLabel(L10n.text("common.retry"))
            }
        }
        // Claim action sheet
        .sheet(item: $claimTarget) { target in
            if let ctx = snapshot?.context {
                ClaimActionSheet(action: target) { note, photoData in
                    _ = try await contextRepository.claimAction(
                        context: ctx,
                        actionId: target.raw.id,
                        note: note,
                        photoJpegData: photoData
                    )
                    claimTarget = nil
                    // Logging a slip under a limit isn't a praise moment.
                    if case .atMost = target.raw.rule.goal {} else { praisePoints = target.raw.rule.perCompletion }
                    await reload()
                }
            }
        }
        // Praise moment sheet
        .sheet(isPresented: Binding(
            get: { praisePoints != nil && snapshot != nil },
            set: { if !$0 { praisePoints = nil } }
        )) {
            if let snap = snapshot, let pts = praisePoints {
                PraiseMomentSheet(meta: snap.meta, pointsDelta: pts) {
                    praisePoints = nil
                }
                .presentationDetents([.medium])
            }
        }
        // Create / edit action sheet
        .sheet(isPresented: Binding(
            get: { (creatingAction || editingAction != nil) && snapshot != nil },
            set: {
                if !$0 {
                    creatingAction = false
                    editingAction = nil
                }
            }
        )) {
            if let ctx = snapshot?.context {
                let edit = editingAction
                ActionEditorSheet(
                    existing: edit,
                    onSave: { rule, body, active in
                        if let edit {
                            _ = try await contextRepository.updateAction(
                                context: ctx,
                                actionId: edit.raw.id,
                                rule: rule,
                                body: body,
                                active: active
                            )
                        } else {
                            _ = try await contextRepository.createAction(context: ctx, rule: rule, body: body)
                        }
                        creatingAction = false
                        editingAction = nil
                        await reload()
                    },
                    onDelete: edit.map { item in
                        {
                            try await contextRepository.deleteAction(contextId: ctx.id, actionId: item.raw.id)
                            editingAction = nil
                            await reload()
                        }
                    }
                )
            }
        }
        // Action closed-period history sheet
        .sheet(item: $historyAction) { act in
            ActionHistorySheet(
                action: act,
                contextId: contextId,
                contextRepository: contextRepository
            )
            .presentationDetents([.medium, .large])
        }
        // Create / edit reward sheet
        .sheet(isPresented: Binding(
            get: { (creatingReward || editingReward != nil) && snapshot != nil },
            set: {
                if !$0 {
                    creatingReward = false
                    editingReward = nil
                }
            }
        )) {
            if let ctx = snapshot?.context {
                let edit = editingReward
                RewardEditorSheet(
                    existing: edit,
                    onSave: { cost, maxClaims, body, active in
                        if let edit {
                            _ = try await contextRepository.updateReward(
                                context: ctx,
                                rewardId: edit.raw.id,
                                cost: cost,
                                maxClaims: maxClaims,
                                body: body,
                                active: active
                            )
                        } else {
                            _ = try await contextRepository.createReward(
                                context: ctx,
                                cost: cost,
                                maxClaims: maxClaims,
                                body: body
                            )
                        }
                        creatingReward = false
                        editingReward = nil
                        await reload()
                    },
                    onDelete: edit.map { item in
                        {
                            try await contextRepository.deleteReward(contextId: ctx.id, rewardId: item.raw.id)
                            editingReward = nil
                            await reload()
                        }
                    }
                )
            }
        }
        // Manual points sheet
        .sheet(isPresented: $showManualPoints) {
            if let ctx = snapshot?.context {
                ManualPointsSheet { delta, note in
                    _ = try await contextRepository.adjustPoints(context: ctx, delta: delta, note: note)
                    showManualPoints = false
                    await reload()
                }
                .presentationDetents([.medium])
            }
        }
        // Proof photo viewer sheet
        .sheet(item: $viewingPhoto) { ref in
            ProofPhotoViewerSheet(blobRef: ref, contextRepository: contextRepository)
        }
        // Redeem confirmation alert (with optional note)
        .alert(
            redeemTarget?.body.title ?? "",
            isPresented: Binding(
                get: { redeemTarget != nil },
                set: { if !$0 { redeemTarget = nil } }
            )
        ) {
            TextField(L10n.text("reward.note"), text: $redeemNote)
            Button(L10n.text("reward.claim")) {
                if let reward = redeemTarget, let ctx = snapshot?.context {
                    let noteCopy = redeemNote
                    redeemTarget = nil
                    Task {
                        do {
                            _ = try await contextRepository.redeemReward(context: ctx, rewardId: reward.raw.id, note: noteCopy)
                            await reload()
                        } catch {
                            errorMessage = ErrorMapper.message(for: error)
                        }
                    }
                }
            }
            Button(L10n.text("common.cancel"), role: .cancel) { redeemTarget = nil }
        } message: {
            if let reward = redeemTarget, let snap = snapshot {
                Text(L10n.rewardClaimConfirm(
                    count: reward.raw.cost,
                    points: DisplayHelpers.pointsLabel(snap.meta, count: Int64(reward.raw.cost)),
                    title: reward.body.title
                ))
            }
        }
        // Void claim alert
        .alert(
            L10n.text("void.title"),
            isPresented: Binding(
                get: { voidTarget != nil },
                set: { if !$0 { voidTarget = nil } }
            )
        ) {
            TextField(L10n.text("void.reason"), text: $voidReason)
            Button(L10n.text("void.action"), role: .destructive) {
                if let comp = voidTarget, let ctx = snapshot?.context {
                    let reasonCopy = voidReason
                    voidTarget = nil
                    Task {
                        do {
                            _ = try await contextRepository.voidCompletion(context: ctx, completionId: comp.raw.id, reason: reasonCopy)
                            await reload()
                        } catch {
                            errorMessage = ErrorMapper.message(for: error)
                        }
                    }
                }
            }
            Button(L10n.text("common.cancel"), role: .cancel) { voidTarget = nil }
        } message: {
            Text(L10n.text("void.body"))
        }
        // Decline redemption alert
        .alert(
            L10n.text("reward.decline"),
            isPresented: Binding(
                get: { declineTarget != nil },
                set: { if !$0 { declineTarget = nil } }
            )
        ) {
            TextField(L10n.text("void.reason"), text: $declineReason)
            Button(L10n.text("reward.decline"), role: .destructive) {
                if let red = declineTarget, let ctx = snapshot?.context {
                    let reasonCopy = declineReason
                    declineTarget = nil
                    Task {
                        do {
                            _ = try await contextRepository.declineRedemption(context: ctx, redemptionId: red.raw.id, reason: reasonCopy)
                            await reload()
                        } catch {
                            errorMessage = ErrorMapper.message(for: error)
                        }
                    }
                }
            }
            Button(L10n.text("common.cancel"), role: .cancel) { declineTarget = nil }
        } message: {
            Text(L10n.text("reward.decline_body"))
        }
        .task(id: contextId) {
            await reload()
        }
        .onChange(of: pushManager.lastSyncPing) { _, _ in
            Task { await reload() }
        }
    }

    private var navTitle: String {
        guard let ctx = snapshot?.context else {
            return L10n.text("common.loading")
        }
        return ctx.isSolo ? L10n.text("solo.title") : "@\(ctx.partner?.username ?? "?")"
    }

    private func reload() async {
        loading = true
        errorMessage = nil
        do {
            snapshot = try await contextRepository.loadContext(contextId: contextId)
            loading = false
        } catch {
            loading = false
            errorMessage = ErrorMapper.message(for: error)
        }
    }
}
