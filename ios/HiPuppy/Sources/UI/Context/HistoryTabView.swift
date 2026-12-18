import SwiftUI

public struct HistoryTabView: View {
    @Environment(\.hiPuppyColors) private var colors

    let snapshot: ContextSnapshot
    let onRefresh: () async -> Void
    let onViewPhoto: (BlobRef) -> Void
    let onVoid: (DecryptedCompletion) -> Void

    public var body: some View {
        let actionTitleById = Dictionary(uniqueKeysWithValues: snapshot.actions.map { ($0.raw.id, $0.body.title) })
        let rewardTitleById = Dictionary(uniqueKeysWithValues: snapshot.rewards.map { ($0.raw.id, $0.body.title) })
        let completionById = Dictionary(uniqueKeysWithValues: snapshot.completions.map { ($0.raw.id, $0) })
        let redemptionById = Dictionary(uniqueKeysWithValues: snapshot.redemptions.map { ($0.raw.id, $0) })
        let domTitle = DisplayHelpers.domTitleLabel(snapshot.meta)

        ScrollView {
            LazyVStack(alignment: .leading, spacing: 10) {
                if snapshot.ledger.isEmpty && snapshot.completions.isEmpty {
                    Text(L10n.text("history.empty"))
                        .font(.body)
                        .foregroundStyle(colors.onSurfaceVariant)
                        .themedCard()
                } else {
                    ForEach(snapshot.ledger) { entry in
                        let refId = entry.raw.refId
                        let comp = refId.flatMap { completionById[$0] }
                        let red = refId.flatMap { redemptionById[$0] }
                        let label = ledgerLabel(
                            entry: entry,
                            comp: comp,
                            red: red,
                            actionTitleById: actionTitleById,
                            rewardTitleById: rewardTitleById,
                            domTitle: domTitle
                        )

                        VStack(alignment: .leading, spacing: 6) {
                            HStack(alignment: .top) {
                                Text(label)
                                    .font(.headline)
                                    .foregroundStyle(colors.onSurface)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                Text(entry.raw.delta > 0 ? "+\(entry.raw.delta)" : "\(entry.raw.delta)")
                                    .font(.headline.monospacedDigit())
                                    .foregroundStyle(entry.raw.delta >= 0 ? colors.points : colors.error)
                            }

                            if let note = comp?.body?.note, !note.isEmpty {
                                Text(note)
                                    .font(.subheadline)
                                    .foregroundStyle(colors.onSurface)
                            }

                            if let entryNote = entry.note, !entryNote.isEmpty {
                                Text(
                                    entry.raw.reason == "void"
                                        ? L10n.historyVoidedReason(entryNote)
                                        : entryNote
                                )
                                .font(.subheadline)
                                .foregroundStyle(colors.onSurfaceVariant)
                            }

                            HStack(spacing: 10) {
                                Text(DisplayHelpers.shortTimestamp(entry.raw.createdAt))
                                    .font(.caption)
                                    .foregroundStyle(colors.onSurfaceVariant)
                                    .frame(maxWidth: .infinity, alignment: .leading)

                                if let proofs = comp?.body?.proof {
                                    ForEach(proofs) { ref in
                                        Button {
                                            onViewPhoto(ref)
                                        } label: {
                                            Label(L10n.text("history.view_photo"), systemImage: "photo")
                                                .font(.caption.weight(.semibold))
                                        }
                                        .buttonStyle(.glass)
                                    }
                                }

                                if snapshot.context.isDom,
                                   entry.raw.reason == "completion",
                                   let comp,
                                   comp.raw.voidedAt == nil
                                {
                                    Button(L10n.text("void.action")) {
                                        onVoid(comp)
                                    }
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(colors.error)
                                }
                            }
                        }
                        .themedCard(cornerRadius: 18)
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

    private func ledgerLabel(
        entry: DecryptedLedgerEntry,
        comp: DecryptedCompletion?,
        red: DecryptedRedemption?,
        actionTitleById: [String: String],
        rewardTitleById: [String: String],
        domTitle: String
    ) -> String {
        switch entry.raw.reason {
        case "completion":
            let title = comp.flatMap { actionTitleById[$0.raw.actionId] } ?? "?"
            return L10n.historyCompletion(title: title)
        case "void":
            let title = comp.flatMap { actionTitleById[$0.raw.actionId] } ?? "?"
            return L10n.historyVoided(title: title)
        case "period_success":
            let title = entry.raw.refId.flatMap { actionTitleById[$0] } ?? "?"
            return L10n.historyPeriodSuccess(title: title)
        case "period_fail":
            let title = entry.raw.refId.flatMap { actionTitleById[$0] } ?? "?"
            return L10n.historyPeriodFail(title: title)
        case "redemption":
            let title = red.flatMap { rewardTitleById[$0.raw.rewardId] } ?? "?"
            return L10n.historyRedemption(title: title)
        case "refund":
            let title = red.flatMap { rewardTitleById[$0.raw.rewardId] } ?? "?"
            return L10n.historyRefund(title: title)
        case "manual":
            return entry.raw.delta >= 0
                ? L10n.historyManualGive(title: domTitle)
                : L10n.historyManualTake(title: domTitle)
        default:
            return entry.raw.reason
        }
    }
}
