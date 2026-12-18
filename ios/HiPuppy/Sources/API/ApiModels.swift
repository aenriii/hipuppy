import Foundation

public enum HiPuppyJSON {
    public static func makeDecoder() -> JSONDecoder {
        JSONDecoder()
    }

    public static func makeEncoder(pretty: Bool = false) -> JSONEncoder {
        let encoder = JSONEncoder()
        if pretty {
            encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        }
        return encoder
    }

    public static func encodeToString<T: Encodable>(_ value: T, pretty: Bool = false) throws -> String {
        let data = try makeEncoder(pretty: pretty).encode(value)
        guard let str = String(data: data, encoding: .utf8) else {
            throw EncodingError.invalidValue(value, .init(codingPath: [], debugDescription: "UTF-8 encoding failed"))
        }
        return str
    }

    public static func decode<T: Decodable>(_ type: T.Type, from string: String) throws -> T {
        guard let data = string.data(using: .utf8) else {
            throw DecodingError.dataCorrupted(.init(codingPath: [], debugDescription: "Invalid UTF-8"))
        }
        return try makeDecoder().decode(type, from: data)
    }
}

// MARK: - Common wire types

public struct ApiErrorBody: Codable, Equatable, Sendable {
    public let error: String
    public let message: String

    public init(error: String = "generic", message: String = "") {
        self.error = error
        self.message = message
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.error = try c.decodeIfPresent(String.self, forKey: .error) ?? "generic"
        self.message = try c.decodeIfPresent(String.self, forKey: .message) ?? ""
    }
}

public struct OkResponse: Codable, Equatable, Sendable {
    public let ok: Bool

    public init(ok: Bool = true) {
        self.ok = ok
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.ok = try c.decodeIfPresent(Bool.self, forKey: .ok) ?? true
    }
}

public struct PublicIdentityDto: Codable, Equatable, Sendable {
    public let sign: String
    public let enc: String
    public let binding: String

    public init(sign: String, enc: String, binding: String) {
        self.sign = sign
        self.enc = enc
        self.binding = binding
    }
}

public struct WrapDto: Codable, Equatable, Sendable {
    public let unlocker: String
    public let credential: String?
    public let wrapped: String

    public init(unlocker: String, credential: String? = nil, wrapped: String) {
        self.unlocker = unlocker
        self.credential = credential
        self.wrapped = wrapped
    }
}

public struct KeyBundleDto: Codable, Equatable, Sendable {
    public let accountId: String
    public let publicIdentity: PublicIdentityDto
    public let sealedIdentity: String
    public let wraps: [WrapDto]

    enum CodingKeys: String, CodingKey {
        case accountId = "account_id"
        case publicIdentity = "public_identity"
        case sealedIdentity = "sealed_identity"
        case wraps
    }

    public init(accountId: String, publicIdentity: PublicIdentityDto, sealedIdentity: String, wraps: [WrapDto]) {
        self.accountId = accountId
        self.publicIdentity = publicIdentity
        self.sealedIdentity = sealedIdentity
        self.wraps = wraps
    }
}

public struct AccountBundleDto: Codable, Equatable, Sendable {
    public let username: String
    public let publicIdentity: PublicIdentityDto
    public let sealedIdentity: String
    public let recoveryPk: String
    public let wraps: [WrapDto]
    public let ageConfirmed: Bool
    public let termsVersion: Int
    public let platform: String

    enum CodingKeys: String, CodingKey {
        case username
        case publicIdentity = "public_identity"
        case sealedIdentity = "sealed_identity"
        case recoveryPk = "recovery_pk"
        case wraps
        case ageConfirmed = "age_confirmed"
        case termsVersion = "terms_version"
        case platform
    }

    public init(
        username: String,
        publicIdentity: PublicIdentityDto,
        sealedIdentity: String,
        recoveryPk: String,
        wraps: [WrapDto],
        ageConfirmed: Bool,
        termsVersion: Int,
        platform: String = "ios"
    ) {
        self.username = username
        self.publicIdentity = publicIdentity
        self.sealedIdentity = sealedIdentity
        self.recoveryPk = recoveryPk
        self.wraps = wraps
        self.ageConfirmed = ageConfirmed
        self.termsVersion = termsVersion
        self.platform = platform
    }
}

public struct SessionOut: Codable, Equatable, Sendable {
    public let accessToken: String
    public let accessExpiresAt: String
    public let refreshToken: String
    public let refreshExpiresAt: String
    public let sessionId: String
    public let keys: KeyBundleDto

    enum CodingKeys: String, CodingKey {
        case accessToken = "access_token"
        case accessExpiresAt = "access_expires_at"
        case refreshToken = "refresh_token"
        case refreshExpiresAt = "refresh_expires_at"
        case sessionId = "session_id"
        case keys
    }
}

public struct TokensOut: Codable, Equatable, Sendable {
    public let accessToken: String
    public let accessExpiresAt: String
    public let refreshToken: String
    public let refreshExpiresAt: String

    enum CodingKeys: String, CodingKey {
        case accessToken = "access_token"
        case accessExpiresAt = "access_expires_at"
        case refreshToken = "refresh_token"
        case refreshExpiresAt = "refresh_expires_at"
    }
}

public struct SealedContextKeyDto: Codable, Equatable, Sendable {
    public let enc: String
    public let ct: String
    public let sig: String

    public init(enc: String, ct: String, sig: String) {
        self.enc = enc
        self.ct = ct
        self.sig = sig
    }
}

// MARK: - Auth endpoints

public struct PowOut: Codable, Equatable, Sendable {
    public let challenge: String
    public let difficulty: Int
}

public struct PasswordSignupStartRequest: Codable, Equatable, Sendable {
    public let email: String
    public let registrationRequest: String

    enum CodingKeys: String, CodingKey {
        case email
        case registrationRequest = "registration_request"
    }
}

public struct TotpSetupDto: Codable, Equatable, Sendable {
    public let secret: String
    public let uri: String
}

public struct PasswordSignupStartResponse: Codable, Equatable, Sendable {
    public let ceremony: String
    public let registrationResponse: String
    public let totp: TotpSetupDto

    enum CodingKeys: String, CodingKey {
        case ceremony
        case registrationResponse = "registration_response"
        case totp
    }
}

public struct PasswordSignupFinishRequest: Codable, Equatable, Sendable {
    public let ceremony: String
    public let registrationUpload: String
    public let totpCode: String
    public let account: JSONValue

    enum CodingKeys: String, CodingKey {
        case ceremony
        case registrationUpload = "registration_upload"
        case totpCode = "totp_code"
        case account
    }
}

public struct PasswordLoginStartRequest: Codable, Equatable, Sendable {
    public let email: String
    public let credentialRequest: String

    enum CodingKeys: String, CodingKey {
        case email
        case credentialRequest = "credential_request"
    }
}

public struct PasswordLoginStartResponse: Codable, Equatable, Sendable {
    public let ceremony: String
    public let credentialResponse: String

    enum CodingKeys: String, CodingKey {
        case ceremony
        case credentialResponse = "credential_response"
    }
}

public struct PasswordLoginFinishRequest: Codable, Equatable, Sendable {
    public let ceremony: String
    public let credentialFinalization: String
    public let totpCode: String
    public let platform: String

    enum CodingKeys: String, CodingKey {
        case ceremony
        case credentialFinalization = "credential_finalization"
        case totpCode = "totp_code"
        case platform
    }

    public init(ceremony: String, credentialFinalization: String, totpCode: String, platform: String = "ios") {
        self.ceremony = ceremony
        self.credentialFinalization = credentialFinalization
        self.totpCode = totpCode
        self.platform = platform
    }
}

public struct PasskeySignupStartRequest: Codable, Equatable, Sendable {
    public let username: String
    public let powChallenge: String
    public let powNonce: UInt64

    enum CodingKeys: String, CodingKey {
        case username
        case powChallenge = "pow_challenge"
        case powNonce = "pow_nonce"
    }
}

public struct PasskeyStartResponse: Codable, Equatable, Sendable {
    public let ceremony: String
    public let options: JSONValue
}

public struct PasskeySignupFinishRequest: Codable, Equatable, Sendable {
    public let ceremony: String
    public let credential: JSONValue
    public let account: JSONValue
}

public struct PasskeyLoginStartRequest: Codable, Equatable, Sendable {
    public let username: String
}

public struct PasskeyLoginFinishRequest: Codable, Equatable, Sendable {
    public let ceremony: String
    public let credential: JSONValue
    public let platform: String

    public init(ceremony: String, credential: JSONValue, platform: String = "ios") {
        self.ceremony = ceremony
        self.credential = credential
        self.platform = platform
    }
}

public struct OAuthSignInRequest: Codable, Equatable, Sendable {
    public let provider: String
    public let idToken: String?
    public let code: String?
    public let codeVerifier: String?
    public let redirectUri: String?
    public let platform: String

    enum CodingKeys: String, CodingKey {
        case provider
        case idToken = "id_token"
        case code
        case codeVerifier = "code_verifier"
        case redirectUri = "redirect_uri"
        case platform
    }

    public init(
        provider: String,
        idToken: String? = nil,
        code: String? = nil,
        codeVerifier: String? = nil,
        redirectUri: String? = nil,
        platform: String = "ios"
    ) {
        self.provider = provider
        self.idToken = idToken
        self.code = code
        self.codeVerifier = codeVerifier
        self.redirectUri = redirectUri
        self.platform = platform
    }
}

public struct OAuthSignInResponse: Codable, Equatable, Sendable {
    public let status: String
    public let session: SessionOut?
    public let ceremony: String?
}

public struct OAuthSignupRequest: Codable, Equatable, Sendable {
    public let ceremony: String
    public let account: JSONValue
}

public struct RecoveryStartRequest: Codable, Equatable, Sendable {
    public let username: String
}

public struct RecoveryStartResponse: Codable, Equatable, Sendable {
    public let ceremony: String
    public let challenge: String
}

public struct RecoveryFinishRequest: Codable, Equatable, Sendable {
    public let ceremony: String
    public let signature: String
    public let platform: String

    public init(ceremony: String, signature: String, platform: String = "ios") {
        self.ceremony = ceremony
        self.signature = signature
        self.platform = platform
    }
}

public struct RefreshRequest: Codable, Equatable, Sendable {
    public let refreshToken: String

    enum CodingKeys: String, CodingKey {
        case refreshToken = "refresh_token"
    }
}

// MARK: - Me endpoints

public struct LoginMethodsDto: Codable, Equatable, Sendable {
    public let password: Bool
    public let passkeys: Int
    public let oauth: [String]

    public init(password: Bool, passkeys: Int, oauth: [String] = []) {
        self.password = password
        self.passkeys = passkeys
        self.oauth = oauth
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.password = try c.decode(Bool.self, forKey: .password)
        self.passkeys = try c.decode(Int.self, forKey: .passkeys)
        self.oauth = try c.decodeIfPresent([String].self, forKey: .oauth) ?? []
    }
}

public struct MeOut: Codable, Equatable, Sendable {
    public let accountId: String
    public let username: String?
    public let createdAt: String
    public let publicIdentity: PublicIdentityDto
    public let sealedProfile: String?
    public let login: LoginMethodsDto

    enum CodingKeys: String, CodingKey {
        case accountId = "account_id"
        case username
        case createdAt = "created_at"
        case publicIdentity = "public_identity"
        case sealedProfile = "sealed_profile"
        case login
    }
}

public struct DeleteMeRequest: Codable, Equatable, Sendable {
    public let confirm: String
}

public struct SetUsernameRequest: Codable, Equatable, Sendable {
    public let username: String
}

public struct SetProfileRequest: Codable, Equatable, Sendable {
    public let sealedProfile: String?

    enum CodingKeys: String, CodingKey {
        case sealedProfile = "sealed_profile"
    }
}

public struct DeleteWrapRequest: Codable, Equatable, Sendable {
    public let unlocker: String
    public let credential: String?
}

public struct RotateRecoveryRequest: Codable, Equatable, Sendable {
    public let recoveryPk: String
    public let wrap: JSONValue

    enum CodingKeys: String, CodingKey {
        case recoveryPk = "recovery_pk"
        case wrap
    }
}

public struct PasswordChangeStartRequest: Codable, Equatable, Sendable {
    public let registrationRequest: String

    enum CodingKeys: String, CodingKey {
        case registrationRequest = "registration_request"
    }
}

public struct PasswordChangeStartResponse: Codable, Equatable, Sendable {
    public let ceremony: String
    public let registrationResponse: String

    enum CodingKeys: String, CodingKey {
        case ceremony
        case registrationResponse = "registration_response"
    }
}

public struct PasswordChangeFinishRequest: Codable, Equatable, Sendable {
    public let ceremony: String
    public let registrationUpload: String
    public let wrap: JSONValue
    public let signOutOthers: Bool

    enum CodingKeys: String, CodingKey {
        case ceremony
        case registrationUpload = "registration_upload"
        case wrap
        case signOutOthers = "sign_out_others"
    }
}

public struct PasskeyAddFinishRequest: Codable, Equatable, Sendable {
    public let ceremony: String
    public let credential: JSONValue
}

public struct PasskeyAddFinishResponse: Codable, Equatable, Sendable {
    public let id: String
    public let credential: String
}

public struct PasskeyOut: Codable, Equatable, Sendable, Identifiable {
    public let id: String
    public let credential: String
    public let createdAt: String
    public let lastUsedAt: String?

    enum CodingKeys: String, CodingKey {
        case id
        case credential
        case createdAt = "created_at"
        case lastUsedAt = "last_used_at"
    }
}

public struct OAuthLinkRequest: Codable, Equatable, Sendable {
    public let provider: String
    public let idToken: String?
    public let code: String?
    public let codeVerifier: String?
    public let redirectUri: String?

    enum CodingKeys: String, CodingKey {
        case provider
        case idToken = "id_token"
        case code
        case codeVerifier = "code_verifier"
        case redirectUri = "redirect_uri"
    }
}

public struct SessionInfoDto: Codable, Equatable, Sendable, Identifiable {
    public let id: String
    public let platform: String
    public let current: Bool
    public let createdAt: String
    public let lastSeenAt: String

    enum CodingKeys: String, CodingKey {
        case id
        case platform
        case current
        case createdAt = "created_at"
        case lastSeenAt = "last_seen_at"
    }
}

public struct PushRegisterRequest: Codable, Equatable, Sendable {
    public let provider: String
    public let token: String
}

public struct NoticeOut: Codable, Equatable, Sendable, Identifiable {
    public let id: String
    public let kind: String
    public let createdAt: String

    enum CodingKeys: String, CodingKey {
        case id
        case kind
        case createdAt = "created_at"
    }
}

public struct PersonOut: Codable, Equatable, Sendable {
    public let accountId: String
    public let username: String
    public let publicIdentity: PublicIdentityDto

    enum CodingKeys: String, CodingKey {
        case accountId = "account_id"
        case username
        case publicIdentity = "public_identity"
    }
}

// MARK: - Requests & Contexts

public struct RequestOut: Codable, Equatable, Sendable, Identifiable {
    public let id: String
    public let direction: String
    public let fromAccount: String
    public let fromUsername: String?
    public let toAccount: String
    public let toUsername: String?
    public let fromRole: String
    public let status: String
    public let sealedBody: String?
    public let createdAt: String

    enum CodingKeys: String, CodingKey {
        case id
        case direction
        case fromAccount = "from_account"
        case fromUsername = "from_username"
        case toAccount = "to_account"
        case toUsername = "to_username"
        case fromRole = "from_role"
        case status
        case sealedBody = "sealed_body"
        case createdAt = "created_at"
    }
}

public struct CreateRequestBody: Codable, Equatable, Sendable {
    public let toUsername: String
    public let role: String
    public let sealedBody: String?

    enum CodingKeys: String, CodingKey {
        case toUsername = "to_username"
        case role
        case sealedBody = "sealed_body"
    }
}

public struct AcceptRequestBody: Codable, Equatable, Sendable {
    public let contextId: String
    public let tz: String
    public let keyForMe: SealedContextKeyDto
    public let keyForThem: SealedContextKeyDto

    enum CodingKeys: String, CodingKey {
        case contextId = "context_id"
        case tz
        case keyForMe = "key_for_me"
        case keyForThem = "key_for_them"
    }
}

public struct PartnerOut: Codable, Equatable, Sendable {
    public let accountId: String
    public let username: String?
    public let publicIdentity: PublicIdentityDto

    enum CodingKeys: String, CodingKey {
        case accountId = "account_id"
        case username
        case publicIdentity = "public_identity"
    }
}

public struct ContextOut: Codable, Equatable, Sendable, Identifiable {
    public let id: String
    public let role: String
    public let domId: String
    public let subId: String
    public let partner: PartnerOut?
    public let status: String
    public let tz: String
    public let balance: Int64
    public let createdAt: String
    public let pausedAt: String?
    public let sealedKey: SealedContextKeyDto?
    public let keySealerId: String
    public let sealedMeta: String?
    public let metaVersion: Int
    public let sealedLimits: String?
    public let limitsVersion: Int
    public let limitsAckVersion: Int

    enum CodingKeys: String, CodingKey {
        case id
        case role
        case domId = "dom_id"
        case subId = "sub_id"
        case partner
        case status
        case tz
        case balance
        case createdAt = "created_at"
        case pausedAt = "paused_at"
        case sealedKey = "sealed_key"
        case keySealerId = "key_sealer_id"
        case sealedMeta = "sealed_meta"
        case metaVersion = "meta_version"
        case sealedLimits = "sealed_limits"
        case limitsVersion = "limits_version"
        case limitsAckVersion = "limits_ack_version"
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        role = try c.decode(String.self, forKey: .role)
        domId = try c.decode(String.self, forKey: .domId)
        subId = try c.decode(String.self, forKey: .subId)
        partner = try c.decodeIfPresent(PartnerOut.self, forKey: .partner)
        status = try c.decode(String.self, forKey: .status)
        tz = try c.decode(String.self, forKey: .tz)
        balance = try c.decode(Int64.self, forKey: .balance)
        createdAt = try c.decode(String.self, forKey: .createdAt)
        pausedAt = try c.decodeIfPresent(String.self, forKey: .pausedAt)
        sealedKey = try c.decodeIfPresent(SealedContextKeyDto.self, forKey: .sealedKey)
        keySealerId = try c.decode(String.self, forKey: .keySealerId)
        sealedMeta = try c.decodeIfPresent(String.self, forKey: .sealedMeta)
        metaVersion = try c.decodeIfPresent(Int.self, forKey: .metaVersion) ?? 0
        sealedLimits = try c.decodeIfPresent(String.self, forKey: .sealedLimits)
        limitsVersion = try c.decodeIfPresent(Int.self, forKey: .limitsVersion) ?? 0
        limitsAckVersion = try c.decodeIfPresent(Int.self, forKey: .limitsAckVersion) ?? 0
    }

    public var isDom: Bool { role == "dom" || role == "solo" }
    public var isSub: Bool { role == "sub" || role == "solo" }
    public var isSolo: Bool { role == "solo" }
    public var isPaused: Bool { status == "paused" }
}

public struct CreateSoloRequest: Codable, Equatable, Sendable {
    public let id: String
    public let tz: String
    public let key: SealedContextKeyDto
}

public struct VersionedSealedRequest: Codable, Equatable, Sendable {
    public let sealed: String
    public let baseVersion: Int

    enum CodingKeys: String, CodingKey {
        case sealed
        case baseVersion = "base_version"
    }
}

public struct VersionOut: Codable, Equatable, Sendable {
    public let version: Int
}

public struct SetTzRequest: Codable, Equatable, Sendable {
    public let tz: String
}

public struct AckLimitsRequest: Codable, Equatable, Sendable {
    public let version: Int
}

public struct CheckInCreateRequest: Codable, Equatable, Sendable {
    public let id: String
    public let sealedBody: String

    enum CodingKeys: String, CodingKey {
        case id
        case sealedBody = "sealed_body"
    }
}

public struct CheckInOut: Codable, Equatable, Sendable, Identifiable {
    public let id: String
    public let accountId: String
    public let sealedBody: String
    public let createdAt: String

    enum CodingKeys: String, CodingKey {
        case id
        case accountId = "account_id"
        case sealedBody = "sealed_body"
        case createdAt = "created_at"
    }
}

// MARK: - Rules & Schedule

public enum WeekStart: String, Codable, Equatable, Hashable, CaseIterable, Sendable {
    case monday
    case sunday
    case saturday
}

public enum Period: Equatable, Hashable, Sendable, Codable {
    case none
    case daily
    case weekly(weekStart: WeekStart = .monday)
    case monthly
    case everyNDays(n: Int, anchor: String)

    enum CodingKeys: String, CodingKey {
        case kind
        case weekStart = "week_start"
        case n
        case anchor
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let kind = try c.decode(String.self, forKey: .kind)
        switch kind {
        case "none":
            self = .none
        case "daily":
            self = .daily
        case "weekly":
            let ws = try c.decodeIfPresent(WeekStart.self, forKey: .weekStart) ?? .monday
            self = .weekly(weekStart: ws)
        case "monthly":
            self = .monthly
        case "every_n_days":
            let n = try c.decode(Int.self, forKey: .n)
            let anchor = try c.decode(String.self, forKey: .anchor)
            self = .everyNDays(n: n, anchor: anchor)
        default:
            throw DecodingError.dataCorruptedError(forKey: .kind, in: c, debugDescription: "Unknown period kind '\(kind)'")
        }
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        switch self {
        case .none:
            try c.encode("none", forKey: .kind)
        case .daily:
            try c.encode("daily", forKey: .kind)
        case .weekly(let weekStart):
            try c.encode("weekly", forKey: .kind)
            try c.encode(weekStart, forKey: .weekStart)
        case .monthly:
            try c.encode("monthly", forKey: .kind)
        case .everyNDays(let n, let anchor):
            try c.encode("every_n_days", forKey: .kind)
            try c.encode(n, forKey: .n)
            try c.encode(anchor, forKey: .anchor)
        }
    }
}

public enum Goal: Equatable, Hashable, Sendable, Codable {
    case none
    case atLeast(Int)
    case atMost(Int)

    enum CodingKeys: String, CodingKey {
        case kind
        case count
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let kind = try c.decode(String.self, forKey: .kind)
        switch kind {
        case "none":
            self = .none
        case "at_least":
            self = .atLeast(try c.decode(Int.self, forKey: .count))
        case "at_most":
            self = .atMost(try c.decode(Int.self, forKey: .count))
        default:
            throw DecodingError.dataCorruptedError(forKey: .kind, in: c, debugDescription: "Unknown goal kind '\(kind)'")
        }
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        switch self {
        case .none:
            try c.encode("none", forKey: .kind)
        case .atLeast(let count):
            try c.encode("at_least", forKey: .kind)
            try c.encode(count, forKey: .count)
        case .atMost(let count):
            try c.encode("at_most", forKey: .kind)
            try c.encode(count, forKey: .count)
        }
    }
}

public enum ProofRequirement: String, Codable, Equatable, Hashable, CaseIterable, Sendable {
    case none
    case optional
    case required
}

public enum Marker: String, Codable, Equatable, Hashable, CaseIterable, Sendable {
    case sub
    case dom
    case either
}

public struct ActionRule: Codable, Equatable, Sendable {
    public var period: Period
    public var goal: Goal
    public var perCompletion: Int
    public var periodSuccess: Int
    public var periodFail: Int
    public var capPerPeriod: Int?
    public var proof: ProofRequirement
    public var marker: Marker

    enum CodingKeys: String, CodingKey {
        case period
        case goal
        case perCompletion = "per_completion"
        case periodSuccess = "period_success"
        case periodFail = "period_fail"
        case capPerPeriod = "cap_per_period"
        case proof
        case marker
    }

    public init(
        period: Period = .none,
        goal: Goal = .none,
        perCompletion: Int = 1,
        periodSuccess: Int = 0,
        periodFail: Int = 0,
        capPerPeriod: Int? = nil,
        proof: ProofRequirement = .none,
        marker: Marker = .sub
    ) {
        self.period = period
        self.goal = goal
        self.perCompletion = perCompletion
        self.periodSuccess = periodSuccess
        self.periodFail = periodFail
        self.capPerPeriod = capPerPeriod
        self.proof = proof
        self.marker = marker
    }
}

public struct RewardRule: Codable, Equatable, Sendable {
    public var cost: Int64
    public var maxClaims: Int?

    enum CodingKeys: String, CodingKey {
        case cost
        case maxClaims = "max_claims"
    }

    public init(cost: Int64, maxClaims: Int? = nil) {
        self.cost = cost
        self.maxClaims = maxClaims
    }
}

// MARK: - Actions, Completions, Rewards, Redemptions, Ledger

public struct ActionProgressDto: Codable, Equatable, Sendable {
    public let periodKey: String
    public let startsAt: String?
    public let endsAt: String?
    public let count: Int64
    public let canComplete: Bool

    enum CodingKeys: String, CodingKey {
        case periodKey = "period_key"
        case startsAt = "starts_at"
        case endsAt = "ends_at"
        case count
        case canComplete = "can_complete"
    }
}

public struct ActionOut: Codable, Equatable, Sendable, Identifiable {
    public let id: String
    public let rule: ActionRule
    public let sealedBody: String
    public let active: Bool
    public let createdAt: String
    public let updatedAt: String
    public let current: ActionProgressDto
    public let streak: Int64

    enum CodingKeys: String, CodingKey {
        case id
        case rule
        case sealedBody = "sealed_body"
        case active
        case createdAt = "created_at"
        case updatedAt = "updated_at"
        case current
        case streak
    }
}

public struct CreateActionRequest: Codable, Equatable, Sendable {
    public let id: String
    public let rule: ActionRule
    public let sealedBody: String

    enum CodingKeys: String, CodingKey {
        case id
        case rule
        case sealedBody = "sealed_body"
    }
}

public struct UpdateActionRequest: Codable, Equatable, Sendable {
    public let rule: ActionRule?
    public let sealedBody: String?
    public let active: Bool?

    enum CodingKeys: String, CodingKey {
        case rule
        case sealedBody = "sealed_body"
        case active
    }
}

public struct ActionCloseOut: Codable, Equatable, Sendable, Identifiable {
    public let periodKey: String
    public let outcome: String
    public let count: Int
    public let delta: Int
    public let closedAt: String

    public var id: String { periodKey }

    enum CodingKeys: String, CodingKey {
        case periodKey = "period_key"
        case outcome
        case count
        case delta
        case closedAt = "closed_at"
    }
}

public struct CompletionOut: Codable, Equatable, Sendable, Identifiable {
    public let id: String
    public let actionId: String
    public let periodKey: String
    public let markedBy: String?
    public let points: Int
    public let hasProof: Bool
    public let sealedBody: String?
    public let createdAt: String
    public let voidedAt: String?
    public let sealedVoidReason: String?

    enum CodingKeys: String, CodingKey {
        case id
        case actionId = "action_id"
        case periodKey = "period_key"
        case markedBy = "marked_by"
        case points
        case hasProof = "has_proof"
        case sealedBody = "sealed_body"
        case createdAt = "created_at"
        case voidedAt = "voided_at"
        case sealedVoidReason = "sealed_void_reason"
    }
}

public struct CreateCompletionRequest: Codable, Equatable, Sendable {
    public let id: String
    public let actionId: String
    public let sealedBody: String?
    public let hasProof: Bool

    enum CodingKeys: String, CodingKey {
        case id
        case actionId = "action_id"
        case sealedBody = "sealed_body"
        case hasProof = "has_proof"
    }
}

public struct CreateCompletionResponse: Codable, Equatable, Sendable {
    public let completion: CompletionOut
    public let balance: Int64
    public let periodCount: Int64

    enum CodingKeys: String, CodingKey {
        case completion
        case balance
        case periodCount = "period_count"
    }
}

public struct SealedReasonRequest: Codable, Equatable, Sendable {
    public let sealedReason: String?

    enum CodingKeys: String, CodingKey {
        case sealedReason = "sealed_reason"
    }
}

public struct BalanceOut: Codable, Equatable, Sendable {
    public let balance: Int64
}

public struct RewardOut: Codable, Equatable, Sendable, Identifiable {
    public let id: String
    public let cost: Int64
    public let maxClaims: Int?
    public let claimedCount: Int
    public let active: Bool
    public let sealedBody: String
    public let createdAt: String
    public let updatedAt: String

    enum CodingKeys: String, CodingKey {
        case id
        case cost
        case maxClaims = "max_claims"
        case claimedCount = "claimed_count"
        case active
        case sealedBody = "sealed_body"
        case createdAt = "created_at"
        case updatedAt = "updated_at"
    }
}

public struct CreateRewardRequest: Codable, Equatable, Sendable {
    public let id: String
    public let cost: Int64
    public let maxClaims: Int?
    public let sealedBody: String

    enum CodingKeys: String, CodingKey {
        case id
        case cost
        case maxClaims = "max_claims"
        case sealedBody = "sealed_body"
    }
}

public struct UpdateRewardRequest: Encodable, Equatable, Sendable {
    public let cost: Int64?
    public let maxClaimsPresent: Bool
    public let maxClaims: Int?
    public let sealedBody: String?
    public let active: Bool?

    enum CodingKeys: String, CodingKey {
        case cost
        case maxClaims = "max_claims"
        case sealedBody = "sealed_body"
        case active
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encodeIfPresent(cost, forKey: .cost)
        if maxClaimsPresent {
            if let maxClaims {
                try c.encode(maxClaims, forKey: .maxClaims)
            } else {
                try c.encodeNil(forKey: .maxClaims)
            }
        }
        try c.encodeIfPresent(sealedBody, forKey: .sealedBody)
        try c.encodeIfPresent(active, forKey: .active)
    }
}

public struct RedemptionOut: Codable, Equatable, Sendable, Identifiable {
    public let id: String
    public let rewardId: String
    public let cost: Int64
    public let status: String
    public let sealedBody: String?
    public let sealedReason: String?
    public let createdAt: String
    public let resolvedAt: String?

    enum CodingKeys: String, CodingKey {
        case id
        case rewardId = "reward_id"
        case cost
        case status
        case sealedBody = "sealed_body"
        case sealedReason = "sealed_reason"
        case createdAt = "created_at"
        case resolvedAt = "resolved_at"
    }
}

public struct CreateRedemptionRequest: Codable, Equatable, Sendable {
    public let id: String
    public let rewardId: String
    public let sealedBody: String?

    enum CodingKeys: String, CodingKey {
        case id
        case rewardId = "reward_id"
        case sealedBody = "sealed_body"
    }
}

public struct CreateRedemptionResponse: Codable, Equatable, Sendable {
    public let redemption: RedemptionOut
    public let balance: Int64
}

public struct LedgerOut: Codable, Equatable, Sendable, Identifiable {
    public let id: String
    public let delta: Int64
    public let reason: String
    public let refId: String?
    public let sealedNote: String?
    public let createdAt: String

    enum CodingKeys: String, CodingKey {
        case id
        case delta
        case reason
        case refId = "ref_id"
        case sealedNote = "sealed_note"
        case createdAt = "created_at"
    }
}

public struct AdjustLedgerRequest: Codable, Equatable, Sendable {
    public let delta: Int64
    public let sealedNote: String?
    public let idempotencyKey: String

    enum CodingKeys: String, CodingKey {
        case delta
        case sealedNote = "sealed_note"
        case idempotencyKey = "idempotency_key"
    }
}

// MARK: - Blobs & Safety

public struct BlobTicketsRequest: Codable, Equatable, Sendable {
    public let count: Int
}

public struct BlobTicketsResponse: Codable, Equatable, Sendable {
    public let tickets: [String]
}

public struct BlobUploadResponse: Codable, Equatable, Sendable {
    public let id: String
    public let deleteToken: String
    public let expiresInDays: Int

    enum CodingKeys: String, CodingKey {
        case id
        case deleteToken = "delete_token"
        case expiresInDays = "expires_in_days"
    }
}

public struct ReportRequest: Codable, Equatable, Sendable {
    public let username: String?
    public let category: String
    public let sealedEvidence: String?

    enum CodingKeys: String, CodingKey {
        case username
        case category
        case sealedEvidence = "sealed_evidence"
    }
}

public struct ModerationKeyResponse: Codable, Equatable, Sendable {
    public let key: String?
}

// MARK: - Encrypted Payloads (crates/model/src/payloads.rs)

public struct Species: Codable, Equatable, Hashable, Sendable {
    public let kind: String
    public let custom: String?

    enum CodingKeys: String, CodingKey {
        case kind
        case custom
    }

    public static let puppy = Species(kind: "puppy")
    public static let kitty = Species(kind: "kitty")
    public static let bunny = Species(kind: "bunny")
    public static let fox = Species(kind: "fox")
    public static let wolf = Species(kind: "wolf")
    public static let mouse = Species(kind: "mouse")
    public static let pony = Species(kind: "pony")
    public static let dragon = Species(kind: "dragon")

    public static let builtinKinds = ["puppy", "kitty", "bunny", "fox", "wolf", "mouse", "pony", "dragon"]

    public static func custom(_ name: String) -> Species {
        Species(kind: "custom", custom: name)
    }

    public init(kind: String = "puppy", custom: String? = nil) {
        self.kind = kind
        self.custom = custom
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.kind = try c.decodeIfPresent(String.self, forKey: .kind) ?? "puppy"
        self.custom = try c.decodeIfPresent(String.self, forKey: .custom)
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(kind, forKey: .kind)
        if kind == "custom" {
            try c.encode(custom ?? "", forKey: .custom)
        }
    }
}

public struct BlobRef: Codable, Equatable, Hashable, Sendable, Identifiable {
    public let id: String
    public let key: String
    public let deleteToken: String?
    public let mime: String
    public let len: UInt64

    enum CodingKeys: String, CodingKey {
        case id
        case key
        case deleteToken = "delete_token"
        case mime
        case len
    }

    public init(id: String, key: String, deleteToken: String? = nil, mime: String, len: UInt64) {
        self.id = id
        self.key = key
        self.deleteToken = deleteToken
        self.mime = mime
        self.len = len
    }
}

public struct ProfilePayload: Codable, Equatable, Sendable {
    public var v: Int
    public var displayName: String?
    public var pronouns: String?
    public var species: Species
    public var bio: String?
    public var avatar: BlobRef?

    enum CodingKeys: String, CodingKey {
        case v
        case displayName = "display_name"
        case pronouns
        case species
        case bio
        case avatar
    }

    public init(
        v: Int = 1,
        displayName: String? = nil,
        pronouns: String? = nil,
        species: Species = .puppy,
        bio: String? = nil,
        avatar: BlobRef? = nil
    ) {
        self.v = v
        self.displayName = displayName
        self.pronouns = pronouns
        self.species = species
        self.bio = bio
        self.avatar = avatar
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        v = try c.decodeIfPresent(Int.self, forKey: .v) ?? 1
        displayName = try c.decodeIfPresent(String.self, forKey: .displayName)
        pronouns = try c.decodeIfPresent(String.self, forKey: .pronouns)
        species = try c.decodeIfPresent(Species.self, forKey: .species) ?? .puppy
        bio = try c.decodeIfPresent(String.self, forKey: .bio)
        avatar = try c.decodeIfPresent(BlobRef.self, forKey: .avatar)
    }
}

public struct ContextMetaPayload: Codable, Equatable, Sendable {
    public var v: Int
    public var pointsName: String?
    public var pointsNameOne: String?
    public var pointsGlyph: String?
    public var petName: String?
    public var domTitle: String?
    public var praise: String?
    public var subSpecies: Species
    public var domProfile: ProfilePayload?
    public var subProfile: ProfilePayload?

    enum CodingKeys: String, CodingKey {
        case v
        case pointsName = "points_name"
        case pointsNameOne = "points_name_one"
        case pointsGlyph = "points_glyph"
        case petName = "pet_name"
        case domTitle = "dom_title"
        case praise
        case subSpecies = "sub_species"
        case domProfile = "dom_profile"
        case subProfile = "sub_profile"
    }

    public init(
        v: Int = 1,
        pointsName: String? = nil,
        pointsNameOne: String? = nil,
        pointsGlyph: String? = nil,
        petName: String? = nil,
        domTitle: String? = nil,
        praise: String? = nil,
        subSpecies: Species = .puppy,
        domProfile: ProfilePayload? = nil,
        subProfile: ProfilePayload? = nil
    ) {
        self.v = v
        self.pointsName = pointsName
        self.pointsNameOne = pointsNameOne
        self.pointsGlyph = pointsGlyph
        self.petName = petName
        self.domTitle = domTitle
        self.praise = praise
        self.subSpecies = subSpecies
        self.domProfile = domProfile
        self.subProfile = subProfile
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        v = try c.decodeIfPresent(Int.self, forKey: .v) ?? 1
        pointsName = try c.decodeIfPresent(String.self, forKey: .pointsName)
        pointsNameOne = try c.decodeIfPresent(String.self, forKey: .pointsNameOne)
        pointsGlyph = try c.decodeIfPresent(String.self, forKey: .pointsGlyph)
        petName = try c.decodeIfPresent(String.self, forKey: .petName)
        domTitle = try c.decodeIfPresent(String.self, forKey: .domTitle)
        praise = try c.decodeIfPresent(String.self, forKey: .praise)
        subSpecies = try c.decodeIfPresent(Species.self, forKey: .subSpecies) ?? .puppy
        domProfile = try c.decodeIfPresent(ProfilePayload.self, forKey: .domProfile)
        subProfile = try c.decodeIfPresent(ProfilePayload.self, forKey: .subProfile)
    }
}

public struct LimitsPayload: Codable, Equatable, Sendable {
    public var v: Int
    public var hard: [String]
    public var soft: [String]
    public var notes: String?

    public init(v: Int = 1, hard: [String] = [], soft: [String] = [], notes: String? = nil) {
        self.v = v
        self.hard = hard
        self.soft = soft
        self.notes = notes
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        v = try c.decodeIfPresent(Int.self, forKey: .v) ?? 1
        hard = try c.decodeIfPresent([String].self, forKey: .hard) ?? []
        soft = try c.decodeIfPresent([String].self, forKey: .soft) ?? []
        notes = try c.decodeIfPresent(String.self, forKey: .notes)
    }
}

public struct ActionBodyPayload: Codable, Equatable, Sendable {
    public var v: Int
    public var title: String
    public var description: String?
    public var icon: String?
    public var reminders: [String]

    public init(v: Int = 1, title: String = "", description: String? = nil, icon: String? = nil, reminders: [String] = []) {
        self.v = v
        self.title = title
        self.description = description
        self.icon = icon
        self.reminders = reminders
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        v = try c.decodeIfPresent(Int.self, forKey: .v) ?? 1
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
        description = try c.decodeIfPresent(String.self, forKey: .description)
        icon = try c.decodeIfPresent(String.self, forKey: .icon)
        reminders = try c.decodeIfPresent([String].self, forKey: .reminders) ?? []
    }
}

public struct RewardBodyPayload: Codable, Equatable, Sendable {
    public var v: Int
    public var title: String
    public var description: String?
    public var icon: String?

    public init(v: Int = 1, title: String = "", description: String? = nil, icon: String? = nil) {
        self.v = v
        self.title = title
        self.description = description
        self.icon = icon
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        v = try c.decodeIfPresent(Int.self, forKey: .v) ?? 1
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
        description = try c.decodeIfPresent(String.self, forKey: .description)
        icon = try c.decodeIfPresent(String.self, forKey: .icon)
    }
}

public struct CompletionBodyPayload: Codable, Equatable, Sendable {
    public var v: Int
    public var note: String?
    public var proof: [BlobRef]

    public init(v: Int = 1, note: String? = nil, proof: [BlobRef] = []) {
        self.v = v
        self.note = note
        self.proof = proof
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        v = try c.decodeIfPresent(Int.self, forKey: .v) ?? 1
        note = try c.decodeIfPresent(String.self, forKey: .note)
        proof = try c.decodeIfPresent([BlobRef].self, forKey: .proof) ?? []
    }
}

public struct ReasonBodyPayload: Codable, Equatable, Sendable {
    public var v: Int
    public var reason: String?

    public init(v: Int = 1, reason: String? = nil) {
        self.v = v
        self.reason = reason
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        v = try c.decodeIfPresent(Int.self, forKey: .v) ?? 1
        reason = try c.decodeIfPresent(String.self, forKey: .reason)
    }
}

public struct RedemptionBodyPayload: Codable, Equatable, Sendable {
    public var v: Int
    public var note: String?

    public init(v: Int = 1, note: String? = nil) {
        self.v = v
        self.note = note
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        v = try c.decodeIfPresent(Int.self, forKey: .v) ?? 1
        note = try c.decodeIfPresent(String.self, forKey: .note)
    }
}

public enum Mood: String, Codable, Equatable, Hashable, CaseIterable, Sendable {
    case great
    case good
    case okay
    case wobbly
    case needCare = "need_care"

    public var localizationKey: String {
        switch self {
        case .great: "checkin.mood_great"
        case .good: "checkin.mood_good"
        case .okay: "checkin.mood_okay"
        case .wobbly: "checkin.mood_wobbly"
        case .needCare: "checkin.mood_need_care"
        }
    }
}

public struct CheckInBodyPayload: Codable, Equatable, Sendable {
    public var v: Int
    public var mood: Mood
    public var note: String?

    public init(v: Int = 1, mood: Mood, note: String? = nil) {
        self.v = v
        self.mood = mood
        self.note = note
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        v = try c.decodeIfPresent(Int.self, forKey: .v) ?? 1
        mood = try c.decode(Mood.self, forKey: .mood)
        note = try c.decodeIfPresent(String.self, forKey: .note)
    }
}

public struct RequestBodyPayload: Codable, Equatable, Sendable {
    public var v: Int
    public var message: String?

    public init(v: Int = 1, message: String? = nil) {
        self.v = v
        self.message = message
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        v = try c.decodeIfPresent(Int.self, forKey: .v) ?? 1
        message = try c.decodeIfPresent(String.self, forKey: .message)
    }
}

public struct LedgerNotePayload: Codable, Equatable, Sendable {
    public var v: Int
    public var note: String?

    public init(v: Int = 1, note: String? = nil) {
        self.v = v
        self.note = note
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        v = try c.decodeIfPresent(Int.self, forKey: .v) ?? 1
        note = try c.decodeIfPresent(String.self, forKey: .note)
    }
}

// MARK: - Export

public struct RawExportContext: Codable, Equatable, Sendable {
    public let context: ContextOut
    public let actions: [ActionOut]
    public let completions: [CompletionOut]
    public let rewards: [RewardOut]
    public let redemptions: [RedemptionOut]
    public let ledger: [LedgerOut]
    public let checkins: [CheckInOut]

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        context = try c.decode(ContextOut.self, forKey: .context)
        actions = try c.decodeIfPresent([ActionOut].self, forKey: .actions) ?? []
        completions = try c.decodeIfPresent([CompletionOut].self, forKey: .completions) ?? []
        rewards = try c.decodeIfPresent([RewardOut].self, forKey: .rewards) ?? []
        redemptions = try c.decodeIfPresent([RedemptionOut].self, forKey: .redemptions) ?? []
        ledger = try c.decodeIfPresent([LedgerOut].self, forKey: .ledger) ?? []
        checkins = try c.decodeIfPresent([CheckInOut].self, forKey: .checkins) ?? []
    }
}

public struct RawExportResponse: Codable, Equatable, Sendable {
    public let format: String
    public let exportedAt: String
    public let note: String
    public let account: MeOut
    public let keys: KeyBundleDto
    public let sessions: [SessionInfoDto]
    public let blocked: [String]
    public let requests: [RequestOut]
    public let contexts: [RawExportContext]

    enum CodingKeys: String, CodingKey {
        case format
        case exportedAt = "exported_at"
        case note
        case account
        case keys
        case sessions
        case blocked
        case requests
        case contexts
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        format = try c.decodeIfPresent(String.self, forKey: .format) ?? "hipuppy-export-v1"
        exportedAt = try c.decodeIfPresent(String.self, forKey: .exportedAt) ?? ""
        note = try c.decodeIfPresent(String.self, forKey: .note) ?? ""
        account = try c.decode(MeOut.self, forKey: .account)
        keys = try c.decode(KeyBundleDto.self, forKey: .keys)
        sessions = try c.decodeIfPresent([SessionInfoDto].self, forKey: .sessions) ?? []
        blocked = try c.decodeIfPresent([String].self, forKey: .blocked) ?? []
        requests = try c.decodeIfPresent([RequestOut].self, forKey: .requests) ?? []
        contexts = try c.decodeIfPresent([RawExportContext].self, forKey: .contexts) ?? []
    }
}
