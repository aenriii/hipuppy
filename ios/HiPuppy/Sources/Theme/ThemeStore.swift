import Foundation
import Observation
import SwiftUI

public struct ThemeSelection: Equatable, Sendable {
    /// `nil` means follow system appearance (`catppuccin-latte` in light, `catppuccin-mocha` in dark).
    public var packId: String?
    public var accent: String

    public init(packId: String? = nil, accent: String = ThemeStore.defaultAccent) {
        self.packId = packId
        self.accent = accent
    }
}

@MainActor
@Observable
public final class ThemeStore {
    nonisolated public static let defaultLightPackId = "catppuccin-latte"
    nonisolated public static let defaultDarkPackId = "catppuccin-mocha"
    nonisolated public static let defaultAccent = "mauve"

    nonisolated private static let bundledOrder = [
        "catppuccin-latte",
        "catppuccin-frappe",
        "catppuccin-macchiato",
        "catppuccin-mocha",
    ]
    nonisolated private static let keyPackId = "hipuppy.theme.pack_id"
    nonisolated private static let keyAccent = "hipuppy.theme.accent"

    public private(set) var availablePacks: [ThemePack] = []
    public var selection: ThemeSelection

    private let defaults: UserDefaults

    public init(bundle: Bundle = .main, defaults: UserDefaults = .standard) {
        self.defaults = defaults
        let savedPack = defaults.string(forKey: Self.keyPackId)
        let savedAccent = defaults.string(forKey: Self.keyAccent) ?? Self.defaultAccent
        self.selection = ThemeSelection(packId: savedPack, accent: savedAccent)
        loadBundledPacks(from: bundle)
    }

    public func loadBundledPacks(from bundle: Bundle = .main) {
        var loaded: [String: ThemePack] = [:]
        // Look in both a "packs" subdirectory and the bundle root so XcodeGen resource layout always works.
        let subURLs = bundle.urls(forResourcesWithExtension: "json", subdirectory: "packs") ?? []
        let rootURLs = (bundle.urls(forResourcesWithExtension: "json", subdirectory: nil) ?? [])
            .filter { $0.lastPathComponent.hasPrefix("catppuccin-") }

        for url in subURLs + rootURLs {
            if let data = try? Data(contentsOf: url),
               let pack = try? ThemePack.parse(data: data)
            {
                loaded[pack.id] = pack
            }
        }

        availablePacks = loaded.values.sorted { lhs, rhs in
            let li = Self.bundledOrder.firstIndex(of: lhs.id) ?? Int.max
            let ri = Self.bundledOrder.firstIndex(of: rhs.id) ?? Int.max
            if li != ri { return li < ri }
            return lhs.name.lowercased() < rhs.name.lowercased()
        }
    }

    public func selectPack(_ packId: String?) {
        selection.packId = packId
        if let packId {
            defaults.set(packId, forKey: Self.keyPackId)
        } else {
            defaults.removeObject(forKey: Self.keyPackId)
        }
    }

    public func selectAccent(_ accent: String) {
        selection.accent = accent
        defaults.set(accent, forKey: Self.keyAccent)
    }

    public func activePack(systemColorScheme: ColorScheme) -> ThemePack? {
        let effectiveId = selection.packId ?? (
            systemColorScheme == .dark ? Self.defaultDarkPackId : Self.defaultLightPackId
        )
        return availablePacks.first(where: { $0.id == effectiveId })
            ?? availablePacks.first(where: {
                $0.id == (systemColorScheme == .dark ? Self.defaultDarkPackId : Self.defaultLightPackId)
            })
            ?? availablePacks.first
    }

    public func activeAccent(for pack: ThemePack?) -> String {
        guard let pack else { return Self.defaultAccent }
        return pack.accents.contains(selection.accent) ? selection.accent : pack.defaultAccent
    }

    public func resolvedColors(systemColorScheme: ColorScheme) -> HiPuppyColors {
        guard let pack = activePack(systemColorScheme: systemColorScheme) else {
            return .fallbackDark
        }
        let accent = activeAccent(for: pack)
        return (try? ThemeResolver.resolve(pack: pack, accent: accent)) ?? .fallbackDark
    }

    public var preferredColorScheme: ColorScheme? {
        guard let explicitId = selection.packId,
              let pack = availablePacks.first(where: { $0.id == explicitId })
        else {
            return nil
        }
        return pack.dark ? .dark : .light
    }
}

private struct HiPuppyColorsKey: EnvironmentKey {
    static let defaultValue: HiPuppyColors = .fallbackDark
}

public extension EnvironmentValues {
    var hiPuppyColors: HiPuppyColors {
        get { self[HiPuppyColorsKey.self] }
        set { self[HiPuppyColorsKey.self] = newValue }
    }
}
