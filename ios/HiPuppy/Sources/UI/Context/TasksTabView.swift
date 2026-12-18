import SwiftUI

public struct TasksTabView: View {
    @Environment(\.hiPuppyColors) private var colors

    let snapshot: ContextSnapshot
    let onRefresh: () async -> Void
    let onClaim: (DecryptedAction) -> Void
    let onEdit: (DecryptedAction) -> Void
    let onViewHistory: (DecryptedAction) -> Void
    let onVoid: (DecryptedCompletion) -> Void
    let onViewPhoto: (BlobRef) -> Void

    private var grouped: [(key: String, title: String, actions: [DecryptedAction])] {
        let all = snapshot.actions
        let groups: [(String, String, [DecryptedAction])] = [
            ("today", L10n.text("context.today"), all.filter {
                switch $0.raw.rule.period {
                case .daily, .everyNDays: true
                default: false
                }
            }),
            ("week", L10n.text("context.this_week"), all.filter {
                if case .weekly = $0.raw.rule.period { return true }
                return false
            }),
            ("month", L10n.text("context.this_month"), all.filter {
                $0.raw.rule.period == .monthly
            }),
            ("anytime", L10n.text("context.anytime"), all.filter {
                $0.raw.rule.period == .none
            }),
        ]
        return groups.filter { !$0.2.isEmpty }
    }

    public var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 14) {
                if snapshot.actions.isEmpty {
                    Text(
                        snapshot.context.isDom
                            ? L10n.text("context.no_tasks_dom")
                            : L10n.contextNoTasksSub(title: DisplayHelpers.domTitleLabel(snapshot.meta))
                    )
                    .font(.body)
                    .foregroundStyle(colors.onSurfaceVariant)
                    .themedCard()
                } else {
                    ForEach(grouped, id: \.key) { group in
                        Text(group.title)
                            .font(.headline)
                            .foregroundStyle(colors.primary)
                            .padding(.top, 4)

                        ForEach(group.actions) { action in
                            let recent = Array(
                                snapshot.completions
                                    .filter { $0.raw.actionId == action.raw.id && $0.raw.voidedAt == nullString }
                                    .prefix(2)
                            )
                            ActionCardView(
                                action: action,
                                snapshot: snapshot,
                                recentCompletions: recent,
                                onClaim: { onClaim(action) },
                                onEdit: { onEdit(action) },
                                onViewHistory: { onViewHistory(action) },
                                onVoid: onVoid,
                                onViewPhoto: onViewPhoto
                            )
                        }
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

    private var nullString: String? { nil }
}

private struct ActionCardView: View {
    @Environment(\.hiPuppyColors) private var colors

    let action: DecryptedAction
    let snapshot: ContextSnapshot
    let recentCompletions: [DecryptedCompletion]
    let onClaim: () -> Void
    let onEdit: () -> Void
    let onViewHistory: () -> Void
    let onVoid: (DecryptedCompletion) -> Void
    let onViewPhoto: (BlobRef) -> Void

    private var canMark: Bool {
        let ctx = snapshot.context
        let rule = action.raw.rule
        guard !ctx.isPaused && action.raw.active && action.raw.current.canComplete else { return false }
        if ctx.isSolo { return true }
        switch rule.marker {
        case .sub: return ctx.isSub
        case .dom: return ctx.isDom
        case .either: return true
        }
    }

    private func limitText(done: Int64, limit: Int) -> String {
        if done == 0 { return L10n.text("action.limit_clean") }
        if limit == 0 { return L10n.formatPlural("action.limit_slips", done) }
        return L10n.format("action.limit_used", done, Int64(limit))
    }

    private var goalTarget: Int? {
        switch action.raw.rule.goal {
        case .atLeast(let n), .atMost(let n): n
        case .none: nil
        }
    }

    var body: some View {
        let ctx = snapshot.context
        let rule = action.raw.rule

        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 12) {
                ZStack {
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .fill(colors.primaryContainer)
                        .frame(width: 44, height: 44)
                    Image(systemName: ActionIcons.symbol(for: action.body.icon))
                        .foregroundStyle(colors.onPrimaryContainer)
                }

                VStack(alignment: .leading, spacing: 2) {
                    Text(action.body.title)
                        .font(.headline)
                        .foregroundStyle(colors.onSurface)
                    if let desc = action.body.description, !desc.isEmpty {
                        Text(desc)
                            .font(.subheadline)
                            .foregroundStyle(colors.onSurfaceVariant)
                    }
                }

                Spacer()

                Button {
                    onViewHistory()
                } label: {
                    Image(systemName: "chart.bar.xaxis")
                        .font(.subheadline)
                }
                .buttonStyle(.glass)
                .accessibilityLabel(L10n.text("action.history"))

                if ctx.isDom {
                    Button {
                        onEdit()
                    } label: {
                        Image(systemName: "pencil")
                            .font(.subheadline)
                    }
                    .buttonStyle(.glass)
                    .accessibilityLabel(L10n.text("common.edit"))
                }
            }

            HStack(spacing: 12) {
                if case .atMost(let limit) = rule.goal {
                    Text(limitText(done: action.raw.current.count, limit: limit))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(colors.onSurfaceVariant)
                } else if let goalTarget {
                    Text(L10n.actionProgress(done: action.raw.current.count, goal: goalTarget))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(colors.onSurfaceVariant)
                }
                if action.raw.streak > 0 {
                    Label(L10n.actionStreak(count: action.raw.streak), systemImage: "flame.fill")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(colors.points)
                }
                if rule.perCompletion != 0 {
                    Text(rule.perCompletion > 0 ? "+\(rule.perCompletion)" : "\(rule.perCompletion)")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(colors.points)
                }
            }

            if !action.raw.current.canComplete {
                Text(L10n.text("action.cap_reached"))
                    .font(.subheadline)
                    .foregroundStyle(colors.onSurfaceVariant)
            } else if canMark, case .atMost = rule.goal {
                Button(action: onClaim) {
                    Text(L10n.text("action.claim_slip"))
                        .font(.headline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 6)
                }
                .buttonStyle(.glass)
            } else if canMark {
                Button(action: onClaim) {
                    Label(L10n.text("claim.title"), systemImage: "checkmark.circle.fill")
                        .font(.headline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 6)
                }
                .buttonStyle(.glassProminent)
            }

            if !recentCompletions.isEmpty && ctx.isDom {
                Divider()
                ForEach(recentCompletions) { comp in
                    HStack(spacing: 8) {
                        Text(comp.body?.note ?? DisplayHelpers.shortDate(comp.raw.createdAt))
                            .font(.footnote)
                            .foregroundStyle(colors.onSurfaceVariant)
                            .frame(maxWidth: .infinity, alignment: .leading)

                        if let ref = comp.body?.proof.first {
                            Button {
                                onViewPhoto(ref)
                            } label: {
                                Image(systemName: "photo")
                            }
                            .buttonStyle(.glass)
                            .accessibilityLabel(L10n.text("history.view_photo"))
                        }

                        Button(L10n.text("void.action")) {
                            onVoid(comp)
                        }
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(colors.error)
                    }
                }
            }
        }
        .themedCard()
    }
}
