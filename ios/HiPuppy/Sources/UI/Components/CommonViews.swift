import SwiftUI
import UIKit

// MARK: - Domain Formatting Helpers

public enum DisplayHelpers {
    public static func speciesLabel(_ species: Species) -> String {
        switch species.kind {
        case "puppy": return L10n.text("species.puppy")
        case "kitty": return L10n.text("species.kitty")
        case "bunny": return L10n.text("species.bunny")
        case "fox": return L10n.text("species.fox")
        case "wolf": return L10n.text("species.wolf")
        case "mouse": return L10n.text("species.mouse")
        case "pony": return L10n.text("species.pony")
        case "dragon": return L10n.text("species.dragon")
        case "custom":
            if let custom = species.custom, !custom.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                return custom
            }
            return L10n.text("species.custom")
        default:
            return species.custom ?? species.kind
        }
    }

    /// What points are called; pass `count` to get the singular form for ±1.
    public static func pointsLabel(_ meta: ContextMetaPayload, count: Int64? = nil) -> String {
        func clean(_ s: String?) -> String? {
            guard let t = s?.trimmingCharacters(in: .whitespacesAndNewlines), !t.isEmpty else { return nil }
            return t
        }
        if let count, abs(count) == 1 {
            return clean(meta.pointsNameOne) ?? clean(meta.pointsName) ?? L10n.text("context.points_default_one")
        }
        return clean(meta.pointsName) ?? L10n.text("context.points_default")
    }

    public static func domTitleLabel(_ meta: ContextMetaPayload) -> String {
        if let title = meta.domTitle, !title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return title
        }
        return L10n.text("meta.dom_default")
    }

    public static func petNameLabel(_ meta: ContextMetaPayload) -> String {
        if let pet = meta.petName, !pet.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return pet
        }
        return L10n.text("claim.pet_default")
    }

    public static func formatBalance(_ balance: Int64, meta: ContextMetaPayload) -> String {
        let pts = pointsLabel(meta, count: balance)
        let core = L10n.contextBalance(count: balance, points: pts)
        if let glyph = meta.pointsGlyph, !glyph.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return "\(glyph) \(core)"
        }
        return core
    }

    public static func shortTimestamp(_ iso: String) -> String {
        String(iso.prefix(16)).replacingOccurrences(of: "T", with: " ")
    }

    public static func shortDate(_ iso: String) -> String {
        String(iso.prefix(10))
    }

    public static func copyToClipboard(_ text: String) {
        UIPasteboard.general.string = text
    }
}

// MARK: - Banners & Progress

public struct ErrorBanner: View {
    @Environment(\.hiPuppyColors) private var colors
    let message: String?

    public init(_ message: String?) {
        self.message = message
    }

    public var body: some View {
        if let message, !message.isEmpty {
            HStack(spacing: 10) {
                Image(systemName: "exclamationmark.triangle.fill")
                    .foregroundStyle(colors.onErrorContainer)
                Text(message)
                    .font(.subheadline)
                    .foregroundStyle(colors.onErrorContainer)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .background(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .fill(colors.errorContainer)
            )
            .transition(.opacity.combined(with: .move(edge: .top)))
        }
    }
}

public struct StatusBanner: View {
    @Environment(\.hiPuppyColors) private var colors
    let message: String?

    public init(_ message: String?) {
        self.message = message
    }

    public var body: some View {
        if let message, !message.isEmpty {
            HStack(spacing: 10) {
                Image(systemName: "checkmark.circle.fill")
                    .foregroundStyle(colors.onSuccess)
                Text(message)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(colors.onSuccess)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .background(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .fill(colors.success)
            )
            .transition(.opacity.combined(with: .move(edge: .top)))
        }
    }
}

public struct CuteProgressCard: View {
    @Environment(\.hiPuppyColors) private var colors
    let message: String

    public init(_ message: String) {
        self.message = message
    }

    public var body: some View {
        VStack(spacing: 14) {
            ProgressView()
                .controlSize(.large)
                .tint(colors.primary)
            Text(message)
                .font(.body)
                .foregroundStyle(colors.onSurface)
                .multilineTextAlignment(.center)
        }
        .padding(24)
        .frame(maxWidth: .infinity)
        .liquidGlassBadge(cornerRadius: 24)
    }
}

// MARK: - Selectable Chip

public struct SelectableChip: View {
    @Environment(\.hiPuppyColors) private var colors
    let title: String
    let symbol: String?
    let selected: Bool
    let removable: Bool
    let action: () -> Void

    public init(
        _ title: String,
        symbol: String? = nil,
        selected: Bool,
        removable: Bool = false,
        action: @escaping () -> Void
    ) {
        self.title = title
        self.symbol = symbol
        self.selected = selected
        self.removable = removable
        self.action = action
    }

    public var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                if let symbol {
                    Image(systemName: symbol)
                        .font(.footnote.weight(.semibold))
                }
                if !title.isEmpty {
                    Text(title)
                        .font(.subheadline.weight(.medium))
                }
                if removable {
                    Image(systemName: "xmark")
                        .font(.caption2.weight(.bold))
                }
            }
            .foregroundStyle(selected ? colors.onPrimaryContainer : colors.onSurface)
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(
                Capsule()
                    .fill(selected ? colors.primaryContainer : colors.surfaceContainerHigh)
            )
            .overlay(
                Capsule()
                    .strokeBorder(selected ? colors.primary : colors.outlineVariant.opacity(0.6), lineWidth: selected ? 1.5 : 0.75)
            )
        }
        .buttonStyle(.plain)
    }
}

// MARK: - FlowLayout

public struct FlowLayout: Layout {
    public var spacing: CGFloat

    public init(spacing: CGFloat = 8) {
        self.spacing = spacing
    }

    public func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let maxWidth = proposal.width ?? .infinity
        var x: CGFloat = 0
        var y: CGFloat = 0
        var rowHeight: CGFloat = 0
        var totalWidth: CGFloat = 0

        for subview in subviews {
            let size = subview.sizeThatFits(.unspecified)
            if x > 0 && x + size.width > maxWidth {
                x = 0
                y += rowHeight + spacing
                rowHeight = 0
            }
            rowHeight = max(rowHeight, size.height)
            x += size.width + spacing
            totalWidth = max(totalWidth, x - spacing)
        }
        return CGSize(width: min(maxWidth, totalWidth), height: y + rowHeight)
    }

    public func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var x = bounds.minX
        var y = bounds.minY
        var rowHeight: CGFloat = 0

        for subview in subviews {
            let size = subview.sizeThatFits(.unspecified)
            if x > bounds.minX && x + size.width > bounds.maxX {
                x = bounds.minX
                y += rowHeight + spacing
                rowHeight = 0
            }
            subview.place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(size))
            rowHeight = max(rowHeight, size.height)
            x += size.width + spacing
        }
    }
}

// MARK: - Recovery Code Card (shared by Onboarding & Settings Rotate)

public struct RecoveryCodeStepView: View {
    @Environment(\.hiPuppyColors) private var colors

    let title: String
    let displayCode: String
    let busy: Bool
    let busyMessage: String?
    let errorMessage: String?
    let confirmButtonLabel: String
    let onConfirmed: () -> Void

    @State private var typedGroup: String = ""
    @State private var copied: Bool = false
    @State private var showWrong: Bool = false

    public init(
        title: String = L10n.text("recovery.title"),
        displayCode: String,
        busy: Bool,
        busyMessage: String?,
        errorMessage: String?,
        confirmButtonLabel: String = L10n.text("recovery.saved"),
        onConfirmed: @escaping () -> Void
    ) {
        self.title = title
        self.displayCode = displayCode
        self.busy = busy
        self.busyMessage = busyMessage
        self.errorMessage = errorMessage
        self.confirmButtonLabel = confirmButtonLabel
        self.onConfirmed = onConfirmed
    }

    private var lastGroup: String {
        displayCode.split(separator: "-").last.map(String.init)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
    }

    private func normalizeGroup(_ raw: String) -> String {
        raw.trimmingCharacters(in: .whitespacesAndNewlines)
            .uppercased()
            .replacingOccurrences(of: "O", with: "0")
            .replacingOccurrences(of: "I", with: "1")
            .replacingOccurrences(of: "L", with: "1")
    }

    public var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text(title)
                .font(.title.bold())
                .foregroundStyle(colors.onBackground)

            Text(L10n.text("recovery.body"))
                .font(.body)
                .foregroundStyle(colors.onSurfaceVariant)

            VStack(spacing: 12) {
                Text(displayCode)
                    .font(.system(.title3, design: .monospaced).weight(.semibold))
                    .foregroundStyle(colors.onSurface)
                    .multilineTextAlignment(.center)
                    .textSelection(.enabled)

                Button {
                    DisplayHelpers.copyToClipboard(displayCode)
                    copied = true
                } label: {
                    Label(
                        copied ? L10n.text("common.copied") : L10n.text("common.copy"),
                        systemImage: copied ? "checkmark" : "doc.on.doc"
                    )
                }
                .buttonStyle(.glass)
            }
            .frame(maxWidth: .infinity)
            .themedCard(cornerRadius: 22)

            HStack(alignment: .top, spacing: 10) {
                Image(systemName: "shield.lefthalf.filled")
                    .foregroundStyle(colors.onSecondaryContainer)
                Text(L10n.text("recovery.save_hint"))
                    .font(.subheadline)
                    .foregroundStyle(colors.onSecondaryContainer)
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .fill(colors.secondaryContainer)
            )

            VStack(alignment: .leading, spacing: 6) {
                Text(L10n.text("recovery.confirm_title"))
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(colors.onBackground)

                TextField(L10n.text("recovery.confirm_title"), text: $typedGroup)
                    .textInputAutocapitalization(.characters)
                    .autocorrectionDisabled()
                    .font(.system(.body, design: .monospaced))
                    .padding(14)
                    .background(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .fill(colors.surfaceContainerHigh)
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .strokeBorder(showWrong ? colors.error : colors.outlineVariant, lineWidth: 1)
                    )
                    .onChange(of: typedGroup) { _, _ in
                        showWrong = false
                    }

                if showWrong {
                    Text(L10n.text("recovery.confirm_wrong"))
                        .font(.footnote)
                        .foregroundStyle(colors.error)
                }
            }

            ErrorBanner(errorMessage)

            if busy {
                CuteProgressCard(busyMessage ?? L10n.text("common.loading"))
            } else {
                Button {
                    let expected = normalizeGroup(lastGroup)
                    if !expected.isEmpty && normalizeGroup(typedGroup) == expected {
                        onConfirmed()
                    } else {
                        showWrong = true
                    }
                } label: {
                    Text(confirmButtonLabel)
                        .font(.headline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                }
                .buttonStyle(.glassProminent)
            }
        }
    }
}
