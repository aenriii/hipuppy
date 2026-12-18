import Foundation

/// A parsed hi puppy! v1 themepack (`themes/schema.json`).
public struct ThemePack: Codable, Equatable, Sendable, Identifiable {
    public let schema: String?
    public let format: Int
    public let id: String
    public let name: String
    public let author: String
    public let license: String
    public let homepage: String?
    public let version: String
    public let dark: Bool
    public let palette: [String: String]
    public let accents: [String]
    public let defaultAccent: String
    public let roles: ThemeRoles

    enum CodingKeys: String, CodingKey {
        case schema = "$schema"
        case format
        case id
        case name
        case author
        case license
        case homepage
        case version
        case dark
        case palette
        case accents
        case defaultAccent = "default_accent"
        case roles
    }

    public init(
        schema: String? = nil,
        format: Int,
        id: String,
        name: String,
        author: String,
        license: String,
        homepage: String? = nil,
        version: String,
        dark: Bool,
        palette: [String: String],
        accents: [String],
        defaultAccent: String,
        roles: ThemeRoles
    ) {
        self.schema = schema
        self.format = format
        self.id = id
        self.name = name
        self.author = author
        self.license = license
        self.homepage = homepage
        self.version = version
        self.dark = dark
        self.palette = palette
        self.accents = accents
        self.defaultAccent = defaultAccent
        self.roles = roles
    }

    public static func parse(data: Data) throws -> ThemePack {
        let decoder = JSONDecoder()
        return try decoder.decode(ThemePack.self, from: data)
    }

    public static func parse(json: String) throws -> ThemePack {
        guard let data = json.data(using: .utf8) else {
            throw DecodingError.dataCorrupted(.init(codingPath: [], debugDescription: "Invalid UTF-8 string"))
        }
        return try parse(data: data)
    }
}

/// All 40 required semantic UI roles in a v1 themepack.
public struct ThemeRoles: Codable, Equatable, Sendable {
    // Surfaces & neutrals (17)
    public var background: ColorRef
    public var onBackground: ColorRef
    public var surface: ColorRef
    public var surfaceDim: ColorRef
    public var surfaceBright: ColorRef
    public var surfaceContainerLowest: ColorRef
    public var surfaceContainerLow: ColorRef
    public var surfaceContainer: ColorRef
    public var surfaceContainerHigh: ColorRef
    public var surfaceContainerHighest: ColorRef
    public var onSurface: ColorRef
    public var onSurfaceVariant: ColorRef
    public var outline: ColorRef
    public var outlineVariant: ColorRef
    public var inverseSurface: ColorRef
    public var inverseOnSurface: ColorRef
    public var inversePrimary: ColorRef

    // Accents & containers (12)
    public var primary: ColorRef
    public var onPrimary: ColorRef
    public var primaryContainer: ColorRef
    public var onPrimaryContainer: ColorRef
    public var secondary: ColorRef
    public var onSecondary: ColorRef
    public var secondaryContainer: ColorRef
    public var onSecondaryContainer: ColorRef
    public var tertiary: ColorRef
    public var onTertiary: ColorRef
    public var tertiaryContainer: ColorRef
    public var onTertiaryContainer: ColorRef

    // Status, rewards & effects (11)
    public var error: ColorRef
    public var onError: ColorRef
    public var errorContainer: ColorRef
    public var onErrorContainer: ColorRef
    public var success: ColorRef
    public var onSuccess: ColorRef
    public var warning: ColorRef
    public var onWarning: ColorRef
    public var points: ColorRef
    public var scrim: ColorRef
    public var shadow: ColorRef

    enum CodingKeys: String, CodingKey {
        case background
        case onBackground = "on_background"
        case surface
        case surfaceDim = "surface_dim"
        case surfaceBright = "surface_bright"
        case surfaceContainerLowest = "surface_container_lowest"
        case surfaceContainerLow = "surface_container_low"
        case surfaceContainer = "surface_container"
        case surfaceContainerHigh = "surface_container_high"
        case surfaceContainerHighest = "surface_container_highest"
        case onSurface = "on_surface"
        case onSurfaceVariant = "on_surface_variant"
        case outline
        case outlineVariant = "outline_variant"
        case inverseSurface = "inverse_surface"
        case inverseOnSurface = "inverse_on_surface"
        case inversePrimary = "inverse_primary"
        case primary
        case onPrimary = "on_primary"
        case primaryContainer = "primary_container"
        case onPrimaryContainer = "on_primary_container"
        case secondary
        case onSecondary = "on_secondary"
        case secondaryContainer = "secondary_container"
        case onSecondaryContainer = "on_secondary_container"
        case tertiary
        case onTertiary = "on_tertiary"
        case tertiaryContainer = "tertiary_container"
        case onTertiaryContainer = "on_tertiary_container"
        case error
        case onError = "on_error"
        case errorContainer = "error_container"
        case onErrorContainer = "on_error_container"
        case success
        case onSuccess = "on_success"
        case warning
        case onWarning = "on_warning"
        case points
        case scrim
        case shadow
    }
}

/// Non-nested string color reference permitted inside a `ColorRef.mix`.
public enum ColorStringRef: Equatable, Hashable, Sendable {
    case hex(String)
    case palette(String)
    case accent

    public static let accentToken = "$accent"

    public static func parse(_ raw: String) throws -> ColorStringRef {
        if raw == accentToken {
            return .accent
        }
        if raw.hasPrefix("#") {
            guard isValidHex(raw) else {
                throw DecodingError.dataCorrupted(
                    .init(codingPath: [], debugDescription: "Invalid hex color reference '\(raw)' (expected #rrggbb)")
                )
            }
            return .hex(raw)
        }
        guard isValidPaletteName(raw) else {
            throw DecodingError.dataCorrupted(
                .init(
                    codingPath: [],
                    debugDescription: "Invalid color reference '\(raw)': expected #rrggbb, palette name, or '\(accentToken)'"
                )
            )
        }
        return .palette(raw)
    }

    public var rawString: String {
        switch self {
        case .hex(let value): value
        case .palette(let name): name
        case .accent: Self.accentToken
        }
    }

    public static func isValidHex(_ value: String) -> Bool {
        let utf8 = Array(value.utf8)
        guard utf8.count == 7, utf8[0] == UInt8(ascii: "#") else { return false }
        for b in utf8[1...] {
            let isDigit = b >= UInt8(ascii: "0") && b <= UInt8(ascii: "9")
            let isLower = b >= UInt8(ascii: "a") && b <= UInt8(ascii: "f")
            let isUpper = b >= UInt8(ascii: "A") && b <= UInt8(ascii: "F")
            if !(isDigit || isLower || isUpper) {
                return false
            }
        }
        return true
    }

    public static func isValidPaletteName(_ name: String) -> Bool {
        let utf8 = Array(name.utf8)
        guard (1...32).contains(utf8.count) else { return false }
        let first = utf8[0]
        guard first >= UInt8(ascii: "a") && first <= UInt8(ascii: "z") else { return false }
        for b in utf8[1...] {
            let isLower = b >= UInt8(ascii: "a") && b <= UInt8(ascii: "z")
            let isDigit = b >= UInt8(ascii: "0") && b <= UInt8(ascii: "9")
            let isUnderscore = b == UInt8(ascii: "_")
            if !(isLower || isDigit || isUnderscore) {
                return false
            }
        }
        return true
    }
}

/// A color reference inside a themepack's `roles` map:
/// - `hex`: 6-digit `#rrggbb` literal
/// - `palette`: palette color name
/// - `accent`: `"$accent"` user-selected accent token
/// - `mix`: `{"mix": [refA, refB, t]}` linear sRGB interpolation (non-nested)
public enum ColorRef: Equatable, Hashable, Sendable, Codable {
    case hex(String)
    case palette(String)
    case accent
    case mix(refA: ColorStringRef, refB: ColorStringRef, t: Double)

    private struct DynamicKey: CodingKey {
        var stringValue: String
        var intValue: Int? { nil }
        init?(stringValue: String) { self.stringValue = stringValue }
        init?(intValue: Int) { nil }
    }

    public init(from decoder: Decoder) throws {
        if let single = try? decoder.singleValueContainer(),
           let str = try? single.decode(String.self)
        {
            switch try ColorStringRef.parse(str) {
            case .hex(let v): self = .hex(v)
            case .palette(let n): self = .palette(n)
            case .accent: self = .accent
            }
            return
        }

        let container = try decoder.container(keyedBy: DynamicKey.self)
        let keys = Set(container.allKeys.map(\.stringValue))
        guard keys == ["mix"], let mixKey = DynamicKey(stringValue: "mix") else {
            throw DecodingError.dataCorrupted(
                .init(
                    codingPath: decoder.codingPath,
                    debugDescription: "Mix ColorRef object must contain only the 'mix' key, got keys: \(keys)"
                )
            )
        }

        var array = try container.nestedUnkeyedContainer(forKey: mixKey)
        guard !array.isAtEnd else {
            throw DecodingError.dataCorrupted(.init(codingPath: decoder.codingPath, debugDescription: "'mix' array must contain 3 elements"))
        }
        let refAStr = try array.decode(String.self)
        guard !array.isAtEnd else {
            throw DecodingError.dataCorrupted(.init(codingPath: decoder.codingPath, debugDescription: "'mix' array must contain 3 elements"))
        }
        let refBStr = try array.decode(String.self)
        guard !array.isAtEnd else {
            throw DecodingError.dataCorrupted(.init(codingPath: decoder.codingPath, debugDescription: "'mix' array must contain 3 elements"))
        }
        let t = try array.decode(Double.self)
        guard array.isAtEnd else {
            throw DecodingError.dataCorrupted(.init(codingPath: decoder.codingPath, debugDescription: "'mix' array must contain exactly 3 elements"))
        }
        guard !t.isNaN, t >= 0.0, t <= 1.0 else {
            throw DecodingError.dataCorrupted(.init(codingPath: decoder.codingPath, debugDescription: "mix[2] must be within [0, 1], got \(t)"))
        }

        self = .mix(
            refA: try ColorStringRef.parse(refAStr),
            refB: try ColorStringRef.parse(refBStr),
            t: t
        )
    }

    public func encode(to encoder: Encoder) throws {
        switch self {
        case .hex(let value):
            var container = encoder.singleValueContainer()
            try container.encode(value)
        case .palette(let name):
            var container = encoder.singleValueContainer()
            try container.encode(name)
        case .accent:
            var container = encoder.singleValueContainer()
            try container.encode(ColorStringRef.accentToken)
        case .mix(let refA, let refB, let t):
            var container = encoder.container(keyedBy: DynamicKey.self)
            guard let mixKey = DynamicKey(stringValue: "mix") else { return }
            var array = container.nestedUnkeyedContainer(forKey: mixKey)
            try array.encode(refA.rawString)
            try array.encode(refB.rawString)
            try array.encode(t)
        }
    }
}
