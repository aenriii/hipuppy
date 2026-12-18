import Foundation

/// Exact port of `crates/model/src/rules.rs` and `crates/model/src/username.rs`.
public enum RuleValidationError: Equatable, Sendable {
    case goalWithoutPeriod
    case bonusWithoutGoal
    case deltaTooLarge
    case goalOutOfRange
    case badCap
    case badInterval
    case badCost
    case badLimit

    public var localizationKey: String {
        switch self {
        case .goalWithoutPeriod: "error.rule_goal_without_period"
        case .bonusWithoutGoal: "error.rule_bonus_without_goal"
        case .deltaTooLarge: "error.rule_delta_too_large"
        case .goalOutOfRange: "error.rule_goal_out_of_range"
        case .badCap: "error.rule_bad_cap"
        case .badInterval: "error.rule_bad_interval"
        case .badCost: "error.rule_bad_cost"
        case .badLimit: "error.rule_bad_limit"
        }
    }

    public func localizedMessage(bundle: Bundle = .main) -> String {
        L10n.text(localizationKey, bundle: bundle)
    }
}

public enum RuleValidator {
    public static let maxPointDelta: Int = 100_000
    public static let maxGoalCount: Int = 1_000
    public static let maxRewardCost: Int64 = 10_000_000

    private static let reservedUsernames: Set<String> = [
        "admin", "administrator", "root", "system", "support", "help", "staff", "mod", "moderator",
        "official", "security", "abuse", "hipuppy", "hi_puppy", "hi.puppy", "puppy", "api", "www",
        "mail", "noreply", "no_reply", "null", "undefined", "anonymous", "everyone", "here", "me",
        "settings", "about", "privacy", "terms", "legal", "login", "signup", "register",
    ]

    public static func validateActionRule(_ rule: ActionRule) -> RuleValidationError? {
        for delta in [rule.perCompletion, rule.periodSuccess, rule.periodFail] {
            if abs(Int64(delta)) > Int64(maxPointDelta) {
                return .deltaTooLarge
            }
        }
        if case .everyNDays(let n, _) = rule.period {
            if !(2...366).contains(n) {
                return .badInterval
            }
        }
        switch rule.goal {
        case .none:
            if rule.periodSuccess != 0 || rule.periodFail != 0 {
                return .bonusWithoutGoal
            }
        case .atLeast(let count):
            if rule.period == .none {
                return .goalWithoutPeriod
            }
            if count < 1 || count > maxGoalCount {
                return .goalOutOfRange
            }
        case .atMost(let count):
            if rule.period == .none {
                return .goalWithoutPeriod
            }
            if count < 0 || count > maxGoalCount {
                return .goalOutOfRange
            }
        }
        if let cap = rule.capPerPeriod {
            if cap <= 0 || cap > maxGoalCount {
                return .badCap
            }
            if case .atLeast(let count) = rule.goal, cap < count {
                return .badCap
            }
        }
        return nil
    }

    public static func validateRewardRule(_ rule: RewardRule) -> RuleValidationError? {
        if rule.cost <= 0 || rule.cost > maxRewardCost {
            return .badCost
        }
        if let maxClaims = rule.maxClaims, maxClaims <= 0 {
            return .badLimit
        }
        return nil
    }

    public static func normalizeUsername(_ raw: String) -> String {
        var s = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if s.hasPrefix("@") {
            s.removeFirst()
        }
        return s.lowercased()
    }

    public static func isValidUsername(_ raw: String) -> Bool {
        var s = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if s.hasPrefix("@") {
            s.removeFirst()
        }
        guard s.unicodeScalars.allSatisfy(\.isASCII) else { return false }
        let lc = s.lowercased()
        let bytes = Array(lc.utf8)
        guard (3...20).contains(bytes.count) else { return false }

        func isLowerAlpha(_ b: UInt8) -> Bool { b >= UInt8(ascii: "a") && b <= UInt8(ascii: "z") }
        func isDigit(_ b: UInt8) -> Bool { b >= UInt8(ascii: "0") && b <= UInt8(ascii: "9") }
        func isSep(_ b: UInt8) -> Bool { b == UInt8(ascii: ".") || b == UInt8(ascii: "_") }

        guard bytes.allSatisfy({ isLowerAlpha($0) || isDigit($0) || isSep($0) }) else {
            return false
        }
        guard let first = bytes.first, let last = bytes.last else { return false }
        guard (isLowerAlpha(first) || isDigit(first)), (isLowerAlpha(last) || isDigit(last)) else {
            return false
        }
        for i in 0..<(bytes.count - 1) {
            if isSep(bytes[i]) && isSep(bytes[i + 1]) {
                return false
            }
        }
        if reservedUsernames.contains(lc) || lc.contains("hipuppy") {
            return false
        }
        return true
    }
}
