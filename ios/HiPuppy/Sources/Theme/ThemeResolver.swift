import Foundation
import SwiftUI

/// Thrown when a `ThemePack` cannot be resolved (unknown accent, unknown palette ref, bad hex, etc.).
public struct ThemeResolutionError: Error, LocalizedError, Equatable, Sendable {
    public let message: String

    public init(_ message: String) {
        self.message = message
    }

    public var errorDescription: String? { message }
}

/// Platform-independent opaque sRGB color used by `ThemeResolver` so math and hex validation
/// are exact and testable without color-space rounding ambiguity.
public struct RGBColor: Equatable, Hashable, Sendable {
    public let r: UInt8
    public let g: UInt8
    public let b: UInt8

    public init(r: UInt8, g: UInt8, b: UInt8) {
        self.r = r
        self.g = g
        self.b = b
    }

    public var hexString: String {
        String(format: "#%02x%02x%02x", r, g, b)
    }

    public var swiftUIColor: Color {
        Color(
            .sRGB,
            red: Double(r) / 255.0,
            green: Double(g) / 255.0,
            blue: Double(b) / 255.0,
            opacity: 1.0
        )
    }
}

/// All 40 semantic colors resolved from a `ThemePack` and accent selection.
public struct HiPuppyColors: Equatable, Sendable {
    // Surfaces & neutrals (17)
    public let backgroundRGB: RGBColor
    public let onBackgroundRGB: RGBColor
    public let surfaceRGB: RGBColor
    public let surfaceDimRGB: RGBColor
    public let surfaceBrightRGB: RGBColor
    public let surfaceContainerLowestRGB: RGBColor
    public let surfaceContainerLowRGB: RGBColor
    public let surfaceContainerRGB: RGBColor
    public let surfaceContainerHighRGB: RGBColor
    public let surfaceContainerHighestRGB: RGBColor
    public let onSurfaceRGB: RGBColor
    public let onSurfaceVariantRGB: RGBColor
    public let outlineRGB: RGBColor
    public let outlineVariantRGB: RGBColor
    public let inverseSurfaceRGB: RGBColor
    public let inverseOnSurfaceRGB: RGBColor
    public let inversePrimaryRGB: RGBColor

    // Accents & containers (12)
    public let primaryRGB: RGBColor
    public let onPrimaryRGB: RGBColor
    public let primaryContainerRGB: RGBColor
    public let onPrimaryContainerRGB: RGBColor
    public let secondaryRGB: RGBColor
    public let onSecondaryRGB: RGBColor
    public let secondaryContainerRGB: RGBColor
    public let onSecondaryContainerRGB: RGBColor
    public let tertiaryRGB: RGBColor
    public let onTertiaryRGB: RGBColor
    public let tertiaryContainerRGB: RGBColor
    public let onTertiaryContainerRGB: RGBColor

    // Status, rewards & effects (11)
    public let errorRGB: RGBColor
    public let onErrorRGB: RGBColor
    public let errorContainerRGB: RGBColor
    public let onErrorContainerRGB: RGBColor
    public let successRGB: RGBColor
    public let onSuccessRGB: RGBColor
    public let warningRGB: RGBColor
    public let onWarningRGB: RGBColor
    public let pointsRGB: RGBColor
    public let scrimRGB: RGBColor
    public let shadowRGB: RGBColor

    // SwiftUI Color accessors
    public var background: Color { backgroundRGB.swiftUIColor }
    public var onBackground: Color { onBackgroundRGB.swiftUIColor }
    public var surface: Color { surfaceRGB.swiftUIColor }
    public var surfaceDim: Color { surfaceDimRGB.swiftUIColor }
    public var surfaceBright: Color { surfaceBrightRGB.swiftUIColor }
    public var surfaceContainerLowest: Color { surfaceContainerLowestRGB.swiftUIColor }
    public var surfaceContainerLow: Color { surfaceContainerLowRGB.swiftUIColor }
    public var surfaceContainer: Color { surfaceContainerRGB.swiftUIColor }
    public var surfaceContainerHigh: Color { surfaceContainerHighRGB.swiftUIColor }
    public var surfaceContainerHighest: Color { surfaceContainerHighestRGB.swiftUIColor }
    public var onSurface: Color { onSurfaceRGB.swiftUIColor }
    public var onSurfaceVariant: Color { onSurfaceVariantRGB.swiftUIColor }
    public var outline: Color { outlineRGB.swiftUIColor }
    public var outlineVariant: Color { outlineVariantRGB.swiftUIColor }
    public var inverseSurface: Color { inverseSurfaceRGB.swiftUIColor }
    public var inverseOnSurface: Color { inverseOnSurfaceRGB.swiftUIColor }
    public var inversePrimary: Color { inversePrimaryRGB.swiftUIColor }
    public var primary: Color { primaryRGB.swiftUIColor }
    public var onPrimary: Color { onPrimaryRGB.swiftUIColor }
    public var primaryContainer: Color { primaryContainerRGB.swiftUIColor }
    public var onPrimaryContainer: Color { onPrimaryContainerRGB.swiftUIColor }
    public var secondary: Color { secondaryRGB.swiftUIColor }
    public var onSecondary: Color { onSecondaryRGB.swiftUIColor }
    public var secondaryContainer: Color { secondaryContainerRGB.swiftUIColor }
    public var onSecondaryContainer: Color { onSecondaryContainerRGB.swiftUIColor }
    public var tertiary: Color { tertiaryRGB.swiftUIColor }
    public var onTertiary: Color { onTertiaryRGB.swiftUIColor }
    public var tertiaryContainer: Color { tertiaryContainerRGB.swiftUIColor }
    public var onTertiaryContainer: Color { onTertiaryContainerRGB.swiftUIColor }
    public var error: Color { errorRGB.swiftUIColor }
    public var onError: Color { onErrorRGB.swiftUIColor }
    public var errorContainer: Color { errorContainerRGB.swiftUIColor }
    public var onErrorContainer: Color { onErrorContainerRGB.swiftUIColor }
    public var success: Color { successRGB.swiftUIColor }
    public var onSuccess: Color { onSuccessRGB.swiftUIColor }
    public var warning: Color { warningRGB.swiftUIColor }
    public var onWarning: Color { onWarningRGB.swiftUIColor }
    public var points: Color { pointsRGB.swiftUIColor }
    public var scrim: Color { scrimRGB.swiftUIColor }
    public var shadow: Color { shadowRGB.swiftUIColor }

    /// All 40 resolved role values keyed by schema role name (useful for validation and tests).
    public var allRoleHexes: [String: String] {
        [
            "background": backgroundRGB.hexString,
            "on_background": onBackgroundRGB.hexString,
            "surface": surfaceRGB.hexString,
            "surface_dim": surfaceDimRGB.hexString,
            "surface_bright": surfaceBrightRGB.hexString,
            "surface_container_lowest": surfaceContainerLowestRGB.hexString,
            "surface_container_low": surfaceContainerLowRGB.hexString,
            "surface_container": surfaceContainerRGB.hexString,
            "surface_container_high": surfaceContainerHighRGB.hexString,
            "surface_container_highest": surfaceContainerHighestRGB.hexString,
            "on_surface": onSurfaceRGB.hexString,
            "on_surface_variant": onSurfaceVariantRGB.hexString,
            "outline": outlineRGB.hexString,
            "outline_variant": outlineVariantRGB.hexString,
            "inverse_surface": inverseSurfaceRGB.hexString,
            "inverse_on_surface": inverseOnSurfaceRGB.hexString,
            "inverse_primary": inversePrimaryRGB.hexString,
            "primary": primaryRGB.hexString,
            "on_primary": onPrimaryRGB.hexString,
            "primary_container": primaryContainerRGB.hexString,
            "on_primary_container": onPrimaryContainerRGB.hexString,
            "secondary": secondaryRGB.hexString,
            "on_secondary": onSecondaryRGB.hexString,
            "secondary_container": secondaryContainerRGB.hexString,
            "on_secondary_container": onSecondaryContainerRGB.hexString,
            "tertiary": tertiaryRGB.hexString,
            "on_tertiary": onTertiaryRGB.hexString,
            "tertiary_container": tertiaryContainerRGB.hexString,
            "on_tertiary_container": onTertiaryContainerRGB.hexString,
            "error": errorRGB.hexString,
            "on_error": onErrorRGB.hexString,
            "error_container": errorContainerRGB.hexString,
            "on_error_container": onErrorContainerRGB.hexString,
            "success": successRGB.hexString,
            "on_success": onSuccessRGB.hexString,
            "warning": warningRGB.hexString,
            "on_warning": onWarningRGB.hexString,
            "points": pointsRGB.hexString,
            "scrim": scrimRGB.hexString,
            "shadow": shadowRGB.hexString,
        ]
    }

    /// Fallback mocha-like palette if bundled packs are unavailable during previews.
    public static let fallbackDark: HiPuppyColors = {
        let base = RGBColor(r: 0x1e, g: 0x1e, b: 0x2e)
        let mantle = RGBColor(r: 0x18, g: 0x18, b: 0x25)
        let crust = RGBColor(r: 0x11, g: 0x11, b: 0x1b)
        let surface0 = RGBColor(r: 0x31, g: 0x32, b: 0x44)
        let surface1 = RGBColor(r: 0x45, g: 0x47, b: 0x5a)
        let surface2 = RGBColor(r: 0x58, g: 0x5b, b: 0x70)
        let overlay0 = RGBColor(r: 0x6c, g: 0x70, b: 0x86)
        let subtext0 = RGBColor(r: 0xa6, g: 0xad, b: 0xc8)
        let text = RGBColor(r: 0xcd, g: 0xd6, b: 0xf4)
        let mauve = RGBColor(r: 0xcb, g: 0xa6, b: 0xf7)
        let pink = RGBColor(r: 0xf5, g: 0xc2, b: 0xe7)
        let teal = RGBColor(r: 0x94, g: 0xe2, b: 0xd5)
        let red = RGBColor(r: 0xf3, g: 0x8b, b: 0xa8)
        let green = RGBColor(r: 0xa6, g: 0xe3, b: 0xa1)
        let yellow = RGBColor(r: 0xf9, g: 0xe2, b: 0xaf)
        let black = RGBColor(r: 0x00, g: 0x00, b: 0x00)
        return HiPuppyColors(
            backgroundRGB: base,
            onBackgroundRGB: text,
            surfaceRGB: base,
            surfaceDimRGB: mantle,
            surfaceBrightRGB: surface0,
            surfaceContainerLowestRGB: crust,
            surfaceContainerLowRGB: mantle,
            surfaceContainerRGB: surface0,
            surfaceContainerHighRGB: surface1,
            surfaceContainerHighestRGB: surface2,
            onSurfaceRGB: text,
            onSurfaceVariantRGB: subtext0,
            outlineRGB: overlay0,
            outlineVariantRGB: surface2,
            inverseSurfaceRGB: text,
            inverseOnSurfaceRGB: base,
            inversePrimaryRGB: ThemeResolver.mixSrgb(mauve, base, t: 0.35),
            primaryRGB: mauve,
            onPrimaryRGB: crust,
            primaryContainerRGB: ThemeResolver.mixSrgb(base, mauve, t: 0.3),
            onPrimaryContainerRGB: text,
            secondaryRGB: pink,
            onSecondaryRGB: crust,
            secondaryContainerRGB: ThemeResolver.mixSrgb(base, pink, t: 0.3),
            onSecondaryContainerRGB: text,
            tertiaryRGB: teal,
            onTertiaryRGB: crust,
            tertiaryContainerRGB: ThemeResolver.mixSrgb(base, teal, t: 0.3),
            onTertiaryContainerRGB: text,
            errorRGB: red,
            onErrorRGB: crust,
            errorContainerRGB: ThemeResolver.mixSrgb(base, red, t: 0.3),
            onErrorContainerRGB: text,
            successRGB: green,
            onSuccessRGB: crust,
            warningRGB: yellow,
            onWarningRGB: crust,
            pointsRGB: yellow,
            scrimRGB: black,
            shadowRGB: black
        )
    }()
}

/// Resolves a `ThemePack` + accent choice into concrete `HiPuppyColors`.
public enum ThemeResolver {
    public static func resolve(
        pack: ThemePack,
        accent: String? = nil
    ) throws -> HiPuppyColors {
        let chosenAccent = accent ?? pack.defaultAccent
        guard pack.format == 1 else {
            throw ThemeResolutionError("Unsupported themepack format \(pack.format) in pack '\(pack.id)' (expected 1)")
        }
        guard pack.accents.contains(chosenAccent) else {
            throw ThemeResolutionError(
                "Unknown accent '\(chosenAccent)' for pack '\(pack.id)'. Available accents: \(pack.accents.joined(separator: ", "))"
            )
        }

        var parsedPalette: [String: RGBColor] = [:]
        parsedPalette.reserveCapacity(pack.palette.count)
        for (name, hex) in pack.palette {
            parsedPalette[name] = try parseHexColor(hex, context: "palette['\(name)'] in pack '\(pack.id)'")
        }

        guard let accentColor = parsedPalette[chosenAccent] else {
            throw ThemeResolutionError(
                "Accent '\(chosenAccent)' is listed in accents but missing from palette of pack '\(pack.id)'"
            )
        }

        func role(_ name: String, _ ref: ColorRef) throws -> RGBColor {
            try resolveRef(ref, roleName: name, packId: pack.id, palette: parsedPalette, accentColor: accentColor)
        }

        let r = pack.roles
        return try HiPuppyColors(
            backgroundRGB: role("background", r.background),
            onBackgroundRGB: role("on_background", r.onBackground),
            surfaceRGB: role("surface", r.surface),
            surfaceDimRGB: role("surface_dim", r.surfaceDim),
            surfaceBrightRGB: role("surface_bright", r.surfaceBright),
            surfaceContainerLowestRGB: role("surface_container_lowest", r.surfaceContainerLowest),
            surfaceContainerLowRGB: role("surface_container_low", r.surfaceContainerLow),
            surfaceContainerRGB: role("surface_container", r.surfaceContainer),
            surfaceContainerHighRGB: role("surface_container_high", r.surfaceContainerHigh),
            surfaceContainerHighestRGB: role("surface_container_highest", r.surfaceContainerHighest),
            onSurfaceRGB: role("on_surface", r.onSurface),
            onSurfaceVariantRGB: role("on_surface_variant", r.onSurfaceVariant),
            outlineRGB: role("outline", r.outline),
            outlineVariantRGB: role("outline_variant", r.outlineVariant),
            inverseSurfaceRGB: role("inverse_surface", r.inverseSurface),
            inverseOnSurfaceRGB: role("inverse_on_surface", r.inverseOnSurface),
            inversePrimaryRGB: role("inverse_primary", r.inversePrimary),
            primaryRGB: role("primary", r.primary),
            onPrimaryRGB: role("on_primary", r.onPrimary),
            primaryContainerRGB: role("primary_container", r.primaryContainer),
            onPrimaryContainerRGB: role("on_primary_container", r.onPrimaryContainer),
            secondaryRGB: role("secondary", r.secondary),
            onSecondaryRGB: role("on_secondary", r.onSecondary),
            secondaryContainerRGB: role("secondary_container", r.secondaryContainer),
            onSecondaryContainerRGB: role("on_secondary_container", r.onSecondaryContainer),
            tertiaryRGB: role("tertiary", r.tertiary),
            onTertiaryRGB: role("on_tertiary", r.onTertiary),
            tertiaryContainerRGB: role("tertiary_container", r.tertiaryContainer),
            onTertiaryContainerRGB: role("on_tertiary_container", r.onTertiaryContainer),
            errorRGB: role("error", r.error),
            onErrorRGB: role("on_error", r.onError),
            errorContainerRGB: role("error_container", r.errorContainer),
            onErrorContainerRGB: role("on_error_container", r.onErrorContainer),
            successRGB: role("success", r.success),
            onSuccessRGB: role("on_success", r.onSuccess),
            warningRGB: role("warning", r.warning),
            onWarningRGB: role("on_warning", r.onWarning),
            pointsRGB: role("points", r.points),
            scrimRGB: role("scrim", r.scrim),
            shadowRGB: role("shadow", r.shadow)
        )
    }

    private static func resolveRef(
        _ ref: ColorRef,
        roleName: String,
        packId: String,
        palette: [String: RGBColor],
        accentColor: RGBColor
    ) throws -> RGBColor {
        switch ref {
        case .hex(let value):
            return try parseHexColor(value, context: "role '\(roleName)' in pack '\(packId)'")
        case .palette(let name):
            guard let found = palette[name] else {
                throw ThemeResolutionError("Unknown palette color '\(name)' referenced by role '\(roleName)' in pack '\(packId)'")
            }
            return found
        case .accent:
            return accentColor
        case .mix(let refA, let refB, let t):
            let a = try resolveStringRef(refA, roleName: roleName, packId: packId, palette: palette, accentColor: accentColor)
            let b = try resolveStringRef(refB, roleName: roleName, packId: packId, palette: palette, accentColor: accentColor)
            return mixSrgb(a, b, t: t)
        }
    }

    private static func resolveStringRef(
        _ ref: ColorStringRef,
        roleName: String,
        packId: String,
        palette: [String: RGBColor],
        accentColor: RGBColor
    ) throws -> RGBColor {
        switch ref {
        case .hex(let value):
            return try parseHexColor(value, context: "role '\(roleName)' in pack '\(packId)'")
        case .palette(let name):
            guard let found = palette[name] else {
                throw ThemeResolutionError("Unknown palette color '\(name)' referenced by role '\(roleName)' in pack '\(packId)'")
            }
            return found
        case .accent:
            return accentColor
        }
    }

    public static func parseHexColor(_ hex: String, context: String = "color") throws -> RGBColor {
        guard ColorStringRef.isValidHex(hex) else {
            throw ThemeResolutionError("Invalid hex color '\(hex)' in \(context) (expected #rrggbb)")
        }
        let start = hex.index(after: hex.startIndex)
        let rEnd = hex.index(start, offsetBy: 2)
        let gEnd = hex.index(rEnd, offsetBy: 2)
        guard
            let r = UInt8(hex[start..<rEnd], radix: 16),
            let g = UInt8(hex[rEnd..<gEnd], radix: 16),
            let b = UInt8(hex[gEnd...], radix: 16)
        else {
            throw ThemeResolutionError("Invalid hex color '\(hex)' in \(context) (expected #rrggbb)")
        }
        return RGBColor(r: r, g: g, b: b)
    }

    /// Linearly interpolates `a` toward `b` in sRGB channel space, where `t` in `[0, 1]`
    /// is the weight of `b` (`0` = all `a`, `1` = all `b`). Matches Android's `ThemeResolver.mixSrgb`.
    public static func mixSrgb(_ a: RGBColor, _ b: RGBColor, t: Double) -> RGBColor {
        let clampedT = min(max(t, 0.0), 1.0)
        func mixChannel(_ ca: UInt8, _ cb: UInt8) -> UInt8 {
            let mixed = (Double(ca) * (1.0 - clampedT) + Double(cb) * clampedT).rounded(.toNearestOrAwayFromZero)
            return UInt8(min(max(Int(mixed), 0), 255))
        }
        return RGBColor(
            r: mixChannel(a.r, b.r),
            g: mixChannel(a.g, b.g),
            b: mixChannel(a.b, b.b)
        )
    }
}
