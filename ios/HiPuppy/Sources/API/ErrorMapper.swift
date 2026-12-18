import Foundation

public struct ApiError: Error, Equatable, Sendable {
    public let code: String
    public let status: Int
    public let serverMessage: String

    public init(code: String, status: Int, serverMessage: String = "") {
        self.code = code
        self.status = status
        self.serverMessage = serverMessage
    }
}

public struct PhotoTooLargeError: Error, Equatable, Sendable {
    public init() {}
}

public enum AuthFlowError: Error, Equatable, Sendable {
    case cancelled
    case passkeyFailed
    case appleSignInFailed
    case missingCredential
}

public enum ErrorMapper {
    public static let knownCodeMap: [String: String] = [
        "network": "error.network",
        "internal": "error.internal",
        "unauthorized": "error.unauthorized",
        "not_found": "error.not_found",
        "rate_limited": "error.rate_limited",
        "too_large": "error.too_large",
        "bad_username": "error.bad_username",
        "username_taken": "error.username_taken",
        "email_taken": "error.email_taken",
        "bad_email": "error.bad_email",
        "bad_credentials": "error.bad_credentials",
        "bad_totp": "error.bad_totp",
        "totp_reused": "error.totp_reused",
        "ceremony_expired": "error.ceremony_expired",
        "passkey_failed": "error.passkey_failed",
        "age_required": "error.age_required",
        "dom_only": "error.dom_only",
        "sub_only": "error.sub_only",
        "not_your_mark": "error.not_your_mark",
        "proof_required": "error.proof_required",
        "cap_reached": "error.cap_reached",
        "paused": "error.paused",
        "ended": "error.ended",
        "insufficient_points": "error.insufficient_points",
        "sold_out": "error.sold_out",
        "stale": "error.stale",
        "context_exists": "error.context_exists",
        "request_exists": "error.request_exists",
        "last_login_method": "error.last_login_method",
        "unlock": "error.unlock",
        "signature": "error.signature",
        "photo_too_large": "error.photo_too_large",
    ]

    public static func localizationKey(forCode code: String) -> String {
        knownCodeMap[code] ?? "error.generic"
    }

    public static func localizationKey(for error: Error) -> String {
        if let apiError = error as? ApiError {
            return localizationKey(forCode: apiError.code)
        }
        if let coreError = error as? CoreError {
            switch coreError {
            case .Unlock:
                return "error.unlock"
            case .Signature:
                return "error.signature"
            case .Malformed, .Used:
                return "error.generic"
            }
        }
        if error is PhotoTooLargeError {
            return "error.photo_too_large"
        }
        if let authError = error as? AuthFlowError {
            switch authError {
            case .passkeyFailed:
                return "error.passkey_failed"
            case .cancelled, .appleSignInFailed, .missingCredential:
                return "error.generic"
            }
        }
        if error is URLError {
            return "error.network"
        }
        return "error.generic"
    }

    public static func message(for error: Error, bundle: Bundle = .main) -> String {
        L10n.text(localizationKey(for: error), bundle: bundle)
    }

    public static func message(forCode code: String, bundle: Bundle = .main) -> String {
        L10n.text(localizationKey(forCode: code), bundle: bundle)
    }
}
