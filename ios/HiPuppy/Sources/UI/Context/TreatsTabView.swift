import SwiftUI

public struct TreatsTabView: View {
    @Environment(\.hiPuppyColors) private var colors

    let snapshot: ContextSnapshot
    let onRefresh: () async -> Void
    let onClaim: (DecryptedReward) -> Void
    let onEdit: (DecryptedReward) -> Void
    let onFulfill: (DecryptedRedemption) -> Void
    let onDecline: (DecryptedRedemption) -> Void

    public var body: some View {
        let ctx = snapshot.context
        let rewardById = Dictionary(uniqueKeysWithValues: snapshot.rewards.map { ($0.raw.id, $0) })
        let pending = snapshot.redemptions.filter { $0.raw.status == "claimed" }

        ScrollView {
            LazyVStack(alignment: .leading, spacing: 14) {
                if !pending.isEmpty {
                    Text(
                        ctx.isDom
                            ? L10n.text("reward.pending_dom")
                            : L10n.rewardPending(title: DisplayHelpers.domTitleLabel(snapshot.meta))
                    )
                    .font(.headline)
                    .foregroundStyle(colors.primary)

                    ForEach(pending) { red in
                        let title = rewardById[red.raw.rewardId]?.body.title ?? "?"
                        VStack(alignment: .leading, spacing: 8) {
                            Text(title)
                                .font(.headline)
                                .foregroundStyle(colors.onSecondaryContainer)
                            if let note = red.body?.note, !note.isEmpty {
                                Text(note)
                                    .font(.subheadline)
                                    .foregroundStyle(colors.onSecondaryContainer.opacity(0.9))
                            }
                            if ctx.isDom {
                                GlassEffectContainer(spacing: 10) {
                                    HStack(spacing: 10) {
                                        Button(L10n.text("reward.fulfill")) {
                                            onFulfill(red)
                                        }
                                        .buttonStyle(.glassProminent)

                                        Button(L10n.text("reward.decline")) {
                                            onDecline(red)
                                        }
                                        .buttonStyle(.glass)
                                    }
                                }
                            }
                        }
                        .padding(16)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(
                            RoundedRectangle(cornerRadius: 20, style: .continuous)
                                .fill(colors.secondaryContainer)
                        )
                    }
                }

                if snapshot.rewards.isEmpty {
                    Text(
                        ctx.isDom
                            ? L10n.text("context.no_treats_dom")
                            : L10n.text("context.no_treats_sub")
                    )
                    .font(.body)
                    .foregroundStyle(colors.onSurfaceVariant)
                    .themedCard()
                } else {
                    ForEach(snapshot.rewards) { reward in
                        rewardCard(reward)
                    }
                }
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
        }
        .background(colors.background)
        .refreshable {
            await onRefresh()
        }
    }

    private func rewardCard(_ reward: DecryptedReward) -> some View {
        let ctx = snapshot.context
        let remaining = reward.raw.maxClaims.map { max(0, $0 - reward.raw.claimedCount) }
        let soldOut = (remaining ?? 1) <= 0
        let enough = ctx.balance >= reward.raw.cost
        let shortBy = max(0, reward.raw.cost - ctx.balance)

        return VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 12) {
                Image(systemName: ActionIcons.symbol(for: reward.body.icon, fallback: "gift.fill"))
                    .font(.title3)
                    .foregroundStyle(colors.primary)
                VStack(alignment: .leading, spacing: 2) {
                    Text(reward.body.title)
                        .font(.headline)
                        .foregroundStyle(colors.onSurface)
                    if let desc = reward.body.description, !desc.isEmpty {
                        Text(desc)
                            .font(.subheadline)
                            .foregroundStyle(colors.onSurfaceVariant)
                    }
                }
                Spacer()
                if ctx.isDom {
                    Button {
                        onEdit(reward)
                    } label: {
                        Image(systemName: "pencil")
                    }
                    .buttonStyle(.glass)
                    .accessibilityLabel(L10n.text("common.edit"))
                }
            }

            HStack(spacing: 12) {
                Text(L10n.formatPlural("reward.price", reward.raw.cost, DisplayHelpers.pointsLabel(snapshot.meta, count: Int64(reward.raw.cost)) as NSString))
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(colors.points)

                Text(
                    remaining.map { L10n.rewardRemaining(count: $0) }
                        ?? L10n.text("reward.unlimited")
                )
                .font(.subheadline)
                .foregroundStyle(colors.onSurfaceVariant)
            }

            if ctx.isSub && reward.raw.active {
                Button {
                    onClaim(reward)
                } label: {
                    Text(
                        soldOut
                            ? L10n.text("error.sold_out")
                            : (!enough
                                ? L10n.rewardNotEnough(count: shortBy)
                                : L10n.text("reward.claim"))
                    )
                    .font(.headline)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 6)
                }
                .buttonStyle(.glassProminent)
                .disabled(ctx.isPaused || soldOut || !enough)
            }
        }
        .themedCard()
    }
}
