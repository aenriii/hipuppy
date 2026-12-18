import SwiftUI

/// Generic SF Symbols mapping matching the cross-platform action/reward icon names.
public enum ActionIcons {
    public static let all: [(name: String, symbol: String)] = [
        ("pets", "pawprint.fill"),
        ("star", "star.fill"),
        ("heart", "heart.fill"),
        ("sparkle", "sparkles"),
        ("water", "drop.fill"),
        ("shower", "shower.fill"),
        ("sleep", "moon.stars.fill"),
        ("meds", "pills.fill"),
        ("food", "fork.knife"),
        ("cafe", "cup.and.saucer.fill"),
        ("exercise", "figure.run"),
        ("calm", "figure.mind.and.body"),
        ("book", "book.fill"),
        ("music", "music.note"),
        ("spa", "leaf.fill"),
        ("gift", "gift.fill"),
        ("check", "checkmark.circle.fill"),
    ]

    public static func symbol(for name: String?, fallback: String = "pawprint.fill") -> String {
        guard let name else { return fallback }
        return all.first(where: { $0.name == name })?.symbol ?? fallback
    }
}

/// Reusable themed card container with subtle border and rounded corners on top of the themepack canvas.
public struct ThemedCardModifier: ViewModifier {
    @Environment(\.hiPuppyColors) private var colors
    let highlighted: Bool
    let cornerRadius: CGFloat

    public init(highlighted: Bool = false, cornerRadius: CGFloat = 22) {
        self.highlighted = highlighted
        self.cornerRadius = cornerRadius
    }

    public func body(content: Content) -> some View {
        content
            .padding(18)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .fill(highlighted ? colors.primaryContainer : colors.surfaceContainer)
            )
            .overlay(
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .strokeBorder(
                        highlighted ? colors.primary : colors.outlineVariant.opacity(0.45),
                        lineWidth: highlighted ? 1.5 : 0.75
                    )
            )
    }
}

public extension View {
    func themedCard(highlighted: Bool = false, cornerRadius: CGFloat = 22) -> some View {
        modifier(ThemedCardModifier(highlighted: highlighted, cornerRadius: cornerRadius))
    }

    /// Applies an iOS 26 Liquid Glass capsule/rounded card for floating controls, banners, and badges.
    func liquidGlassBadge(cornerRadius: CGFloat = 18) -> some View {
        self.glassEffect(.regular, in: RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
    }

    /// Applies an interactive iOS 26 Liquid Glass chip or control surface.
    func interactiveLiquidGlass(cornerRadius: CGFloat = 18) -> some View {
        self.glassEffect(.regular.interactive(), in: RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
    }
}
