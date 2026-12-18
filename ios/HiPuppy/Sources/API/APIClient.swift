import Foundation

public struct TokenPair: Codable, Equatable, Sendable {
    public let accessToken: String
    public let accessExpiresAt: String
    public let refreshToken: String
    public let refreshExpiresAt: String

    public init(
        accessToken: String,
        accessExpiresAt: String,
        refreshToken: String,
        refreshExpiresAt: String
    ) {
        self.accessToken = accessToken
        self.accessExpiresAt = accessExpiresAt
        self.refreshToken = refreshToken
        self.refreshExpiresAt = refreshExpiresAt
    }
}

public protocol TokenProvider: Sendable {
    func getTokens() async -> TokenPair?
    func saveTokens(_ tokens: TokenPair) async
    func onSessionExpired() async
}

/// Actor-based HTTP client covering every endpoint in `docs/api.md`,
/// with single-flight token refresh on 401 and one automatic retry.
public actor APIClient {
    private let baseURL: String
    private let tokenProvider: any TokenProvider
    private let session: URLSession
    private var inflightRefresh: Task<TokenPair?, Never>?

    public init(
        baseURL: String,
        tokenProvider: any TokenProvider,
        session: URLSession = APIClient.defaultSession()
    ) {
        self.baseURL = baseURL.hasSuffix("/") ? String(baseURL.dropLast()) : baseURL
        self.tokenProvider = tokenProvider
        self.session = session
    }

    public static func defaultSession() -> URLSession {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 30
        config.timeoutIntervalForResource = 60
        config.httpCookieStorage = nil
        config.httpShouldSetCookies = false
        config.urlCache = nil
        return URLSession(configuration: config)
    }

    // MARK: - Auth

    public func pow() async throws -> PowOut {
        try await requestJSON("POST", path: "/auth/pow", body: EmptyBody(), auth: false)
    }

    public func passwordSignupStart(_ req: PasswordSignupStartRequest) async throws -> PasswordSignupStartResponse {
        try await requestJSON("POST", path: "/auth/password/signup/start", body: req, auth: false)
    }

    public func passwordSignupFinish(_ req: PasswordSignupFinishRequest) async throws -> SessionOut {
        try await requestJSON("POST", path: "/auth/password/signup/finish", body: req, auth: false)
    }

    public func passwordLoginStart(_ req: PasswordLoginStartRequest) async throws -> PasswordLoginStartResponse {
        try await requestJSON("POST", path: "/auth/password/login/start", body: req, auth: false)
    }

    public func passwordLoginFinish(_ req: PasswordLoginFinishRequest) async throws -> SessionOut {
        try await requestJSON("POST", path: "/auth/password/login/finish", body: req, auth: false)
    }

    public func passkeySignupStart(_ req: PasskeySignupStartRequest) async throws -> PasskeyStartResponse {
        try await requestJSON("POST", path: "/auth/passkey/signup/start", body: req, auth: false)
    }

    public func passkeySignupFinish(_ req: PasskeySignupFinishRequest) async throws -> SessionOut {
        try await requestJSON("POST", path: "/auth/passkey/signup/finish", body: req, auth: false)
    }

    public func passkeyLoginStart(_ req: PasskeyLoginStartRequest) async throws -> PasskeyStartResponse {
        try await requestJSON("POST", path: "/auth/passkey/login/start", body: req, auth: false)
    }

    public func passkeyLoginFinish(_ req: PasskeyLoginFinishRequest) async throws -> SessionOut {
        try await requestJSON("POST", path: "/auth/passkey/login/finish", body: req, auth: false)
    }

    public func oauthSignIn(_ req: OAuthSignInRequest) async throws -> OAuthSignInResponse {
        try await requestJSON("POST", path: "/auth/oauth", body: req, auth: false)
    }

    public func oauthSignup(_ req: OAuthSignupRequest) async throws -> SessionOut {
        try await requestJSON("POST", path: "/auth/oauth/signup", body: req, auth: false)
    }

    public func recoveryStart(_ req: RecoveryStartRequest) async throws -> RecoveryStartResponse {
        try await requestJSON("POST", path: "/auth/recovery/start", body: req, auth: false)
    }

    public func recoveryFinish(_ req: RecoveryFinishRequest) async throws -> SessionOut {
        try await requestJSON("POST", path: "/auth/recovery/finish", body: req, auth: false)
    }

    public func refresh(refreshToken: String) async throws -> TokensOut {
        try await requestJSON("POST", path: "/auth/refresh", body: RefreshRequest(refreshToken: refreshToken), auth: false)
    }

    @discardableResult
    public func logout() async throws -> OkResponse {
        try await requestJSON("POST", path: "/auth/logout", body: EmptyBody(), auth: true)
    }

    // MARK: - Me

    public func getMe() async throws -> MeOut {
        try await getJSON("/me")
    }

    @discardableResult
    public func deleteMe(confirmUsername: String) async throws -> OkResponse {
        try await requestJSON("DELETE", path: "/me", body: DeleteMeRequest(confirm: confirmUsername))
    }

    @discardableResult
    public func setUsername(_ username: String) async throws -> OkResponse {
        try await requestJSON("PUT", path: "/me/username", body: SetUsernameRequest(username: username))
    }

    @discardableResult
    public func setProfile(sealedProfile: String?) async throws -> OkResponse {
        try await requestJSON("PUT", path: "/me/profile", body: SetProfileRequest(sealedProfile: sealedProfile))
    }

    public func getKeys() async throws -> KeyBundleDto {
        try await getJSON("/me/keys")
    }

    @discardableResult
    public func putWrap(wrapJSON: String) async throws -> OkResponse {
        let obj = try JSONValue.parse(wrapJSON)
        return try await requestJSON("PUT", path: "/me/wraps", body: obj)
    }

    @discardableResult
    public func deleteWrap(unlocker: String, credential: String? = nil) async throws -> OkResponse {
        try await requestJSON("DELETE", path: "/me/wraps", body: DeleteWrapRequest(unlocker: unlocker, credential: credential))
    }

    @discardableResult
    public func rotateRecovery(recoveryPk: String, wrapJSON: String) async throws -> OkResponse {
        let wrapObj = try JSONValue.parse(wrapJSON)
        return try await requestJSON(
            "PUT",
            path: "/me/recovery",
            body: RotateRecoveryRequest(recoveryPk: recoveryPk, wrap: wrapObj)
        )
    }

    public func changePasswordStart(registrationRequest: String) async throws -> PasswordChangeStartResponse {
        try await requestJSON(
            "POST",
            path: "/me/password/start",
            body: PasswordChangeStartRequest(registrationRequest: registrationRequest)
        )
    }

    @discardableResult
    public func changePasswordFinish(
        ceremony: String,
        registrationUpload: String,
        wrapJSON: String,
        signOutOthers: Bool
    ) async throws -> OkResponse {
        let wrapObj = try JSONValue.parse(wrapJSON)
        return try await requestJSON(
            "POST",
            path: "/me/password/finish",
            body: PasswordChangeFinishRequest(
                ceremony: ceremony,
                registrationUpload: registrationUpload,
                wrap: wrapObj,
                signOutOthers: signOutOthers
            )
        )
    }

    public func listPasskeys() async throws -> [PasskeyOut] {
        try await getJSON("/me/passkeys")
    }

    public func addPasskeyStart() async throws -> PasskeyStartResponse {
        try await requestJSON("POST", path: "/me/passkeys/start", body: EmptyBody())
    }

    public func addPasskeyFinish(ceremony: String, credential: JSONValue) async throws -> PasskeyAddFinishResponse {
        try await requestJSON(
            "POST",
            path: "/me/passkeys/finish",
            body: PasskeyAddFinishRequest(ceremony: ceremony, credential: credential)
        )
    }

    @discardableResult
    public func deletePasskey(id: String) async throws -> OkResponse {
        try await deleteEmpty("/me/passkeys/\(encodePath(id))")
    }

    @discardableResult
    public func linkOAuth(_ req: OAuthLinkRequest) async throws -> OkResponse {
        try await requestJSON("POST", path: "/me/oauth", body: req)
    }

    @discardableResult
    public func unlinkOAuth(provider: String) async throws -> OkResponse {
        try await deleteEmpty("/me/oauth/\(encodePath(provider))")
    }

    public func listSessions() async throws -> [SessionInfoDto] {
        try await getJSON("/me/sessions")
    }

    @discardableResult
    public func endSession(id: String) async throws -> OkResponse {
        try await deleteEmpty("/me/sessions/\(encodePath(id))")
    }

    @discardableResult
    public func registerPush(provider: String = "apns", token: String) async throws -> OkResponse {
        try await requestJSON("PUT", path: "/me/push", body: PushRegisterRequest(provider: provider, token: token))
    }

    @discardableResult
    public func unregisterPush() async throws -> OkResponse {
        try await deleteEmpty("/me/push")
    }

    public func listNotices() async throws -> [NoticeOut] {
        try await getJSON("/me/notices")
    }

    @discardableResult
    public func dismissNotice(id: String) async throws -> OkResponse {
        try await deleteEmpty("/me/notices/\(encodePath(id))")
    }

    public func listBlocks() async throws -> [String] {
        try await getJSON("/me/blocks")
    }

    @discardableResult
    public func blockUser(username: String) async throws -> OkResponse {
        try await requestJSON("PUT", path: "/me/blocks/\(encodePath(username))", body: EmptyBody())
    }

    @discardableResult
    public func unblockUser(username: String) async throws -> OkResponse {
        try await deleteEmpty("/me/blocks/\(encodePath(username))")
    }

    public func exportData() async throws -> RawExportResponse {
        try await getJSON("/me/export")
    }

    public func lookupUser(username: String) async throws -> PersonOut {
        try await getJSON("/users/\(encodePath(username))")
    }

    // MARK: - Requests

    public func listRequests() async throws -> [RequestOut] {
        try await getJSON("/requests")
    }

    public func createRequest(_ req: CreateRequestBody) async throws -> RequestOut {
        try await requestJSON("POST", path: "/requests", body: req)
    }

    public func acceptRequest(id: String, body: AcceptRequestBody) async throws -> ContextOut {
        try await requestJSON("POST", path: "/requests/\(encodePath(id))/accept", body: body)
    }

    @discardableResult
    public func denyRequest(id: String) async throws -> OkResponse {
        try await requestJSON("POST", path: "/requests/\(encodePath(id))/deny", body: EmptyBody())
    }

    @discardableResult
    public func cancelRequest(id: String) async throws -> OkResponse {
        try await requestJSON("POST", path: "/requests/\(encodePath(id))/cancel", body: EmptyBody())
    }

    // MARK: - Contexts

    public func listContexts() async throws -> [ContextOut] {
        try await getJSON("/contexts")
    }

    public func getContext(id: String) async throws -> ContextOut {
        try await getJSON("/contexts/\(encodePath(id))")
    }

    public func createSoloContext(_ req: CreateSoloRequest) async throws -> ContextOut {
        try await requestJSON("POST", path: "/contexts/solo", body: req)
    }

    @discardableResult
    public func leaveContext(id: String) async throws -> OkResponse {
        try await deleteEmpty("/contexts/\(encodePath(id))")
    }

    public func setMeta(contextId: String, sealed: String, baseVersion: Int) async throws -> VersionOut {
        try await requestJSON(
            "PUT",
            path: "/contexts/\(encodePath(contextId))/meta",
            body: VersionedSealedRequest(sealed: sealed, baseVersion: baseVersion)
        )
    }

    @discardableResult
    public func setTz(contextId: String, tz: String) async throws -> OkResponse {
        try await requestJSON("PUT", path: "/contexts/\(encodePath(contextId))/tz", body: SetTzRequest(tz: tz))
    }

    public func setLimits(contextId: String, sealed: String, baseVersion: Int) async throws -> VersionOut {
        try await requestJSON(
            "PUT",
            path: "/contexts/\(encodePath(contextId))/limits",
            body: VersionedSealedRequest(sealed: sealed, baseVersion: baseVersion)
        )
    }

    @discardableResult
    public func ackLimits(contextId: String, version: Int) async throws -> OkResponse {
        try await requestJSON(
            "POST",
            path: "/contexts/\(encodePath(contextId))/limits/ack",
            body: AckLimitsRequest(version: version)
        )
    }

    @discardableResult
    public func pauseContext(contextId: String) async throws -> OkResponse {
        try await requestJSON("POST", path: "/contexts/\(encodePath(contextId))/pause", body: EmptyBody())
    }

    @discardableResult
    public func resumeContext(contextId: String) async throws -> OkResponse {
        try await requestJSON("POST", path: "/contexts/\(encodePath(contextId))/resume", body: EmptyBody())
    }

    public func listCheckins(contextId: String, limit: Int? = nil) async throws -> [CheckInOut] {
        let query = buildQuery(["limit": limit.map(String.init)])
        return try await getJSON("/contexts/\(encodePath(contextId))/checkins\(query)")
    }

    @discardableResult
    public func addCheckin(contextId: String, req: CheckInCreateRequest) async throws -> OkResponse {
        try await requestJSON("POST", path: "/contexts/\(encodePath(contextId))/checkins", body: req)
    }

    // MARK: - Actions, Completions, Rewards, Redemptions, Ledger

    public func listActions(contextId: String) async throws -> [ActionOut] {
        try await getJSON("/contexts/\(encodePath(contextId))/actions")
    }

    public func createAction(contextId: String, req: CreateActionRequest) async throws -> ActionOut {
        try await requestJSON("POST", path: "/contexts/\(encodePath(contextId))/actions", body: req)
    }

    public func updateAction(contextId: String, actionId: String, req: UpdateActionRequest) async throws -> ActionOut {
        try await requestJSON(
            "PUT",
            path: "/contexts/\(encodePath(contextId))/actions/\(encodePath(actionId))",
            body: req
        )
    }

    @discardableResult
    public func deleteAction(contextId: String, actionId: String) async throws -> OkResponse {
        try await deleteEmpty("/contexts/\(encodePath(contextId))/actions/\(encodePath(actionId))")
    }

    public func actionHistory(contextId: String, actionId: String) async throws -> [ActionCloseOut] {
        try await getJSON("/contexts/\(encodePath(contextId))/actions/\(encodePath(actionId))/history")
    }

    public func listCompletions(
        contextId: String,
        actionId: String? = nil,
        before: String? = nil,
        limit: Int? = nil
    ) async throws -> [CompletionOut] {
        let query = buildQuery([
            "action": actionId,
            "before": before,
            "limit": limit.map(String.init),
        ])
        return try await getJSON("/contexts/\(encodePath(contextId))/completions\(query)")
    }

    public func createCompletion(contextId: String, req: CreateCompletionRequest) async throws -> CreateCompletionResponse {
        try await requestJSON("POST", path: "/contexts/\(encodePath(contextId))/completions", body: req)
    }

    public func voidCompletion(contextId: String, completionId: String, sealedReason: String?) async throws -> BalanceOut {
        try await requestJSON(
            "POST",
            path: "/contexts/\(encodePath(contextId))/completions/\(encodePath(completionId))/void",
            body: SealedReasonRequest(sealedReason: sealedReason)
        )
    }

    public func listRewards(contextId: String) async throws -> [RewardOut] {
        try await getJSON("/contexts/\(encodePath(contextId))/rewards")
    }

    public func createReward(contextId: String, req: CreateRewardRequest) async throws -> RewardOut {
        try await requestJSON("POST", path: "/contexts/\(encodePath(contextId))/rewards", body: req)
    }

    public func updateReward(contextId: String, rewardId: String, req: UpdateRewardRequest) async throws -> RewardOut {
        try await requestJSON(
            "PUT",
            path: "/contexts/\(encodePath(contextId))/rewards/\(encodePath(rewardId))",
            body: req
        )
    }

    @discardableResult
    public func deleteReward(contextId: String, rewardId: String) async throws -> OkResponse {
        try await deleteEmpty("/contexts/\(encodePath(contextId))/rewards/\(encodePath(rewardId))")
    }

    public func listRedemptions(
        contextId: String,
        before: String? = nil,
        limit: Int? = nil
    ) async throws -> [RedemptionOut] {
        let query = buildQuery(["before": before, "limit": limit.map(String.init)])
        return try await getJSON("/contexts/\(encodePath(contextId))/redemptions\(query)")
    }

    public func createRedemption(contextId: String, req: CreateRedemptionRequest) async throws -> CreateRedemptionResponse {
        try await requestJSON("POST", path: "/contexts/\(encodePath(contextId))/redemptions", body: req)
    }

    @discardableResult
    public func fulfillRedemption(contextId: String, redemptionId: String) async throws -> OkResponse {
        try await requestJSON(
            "POST",
            path: "/contexts/\(encodePath(contextId))/redemptions/\(encodePath(redemptionId))/fulfill",
            body: EmptyBody()
        )
    }

    public func declineRedemption(contextId: String, redemptionId: String, sealedReason: String?) async throws -> BalanceOut {
        try await requestJSON(
            "POST",
            path: "/contexts/\(encodePath(contextId))/redemptions/\(encodePath(redemptionId))/decline",
            body: SealedReasonRequest(sealedReason: sealedReason)
        )
    }

    public func listLedger(
        contextId: String,
        before: String? = nil,
        limit: Int? = nil
    ) async throws -> [LedgerOut] {
        let query = buildQuery(["before": before, "limit": limit.map(String.init)])
        return try await getJSON("/contexts/\(encodePath(contextId))/ledger\(query)")
    }

    public func adjustLedger(contextId: String, req: AdjustLedgerRequest) async throws -> BalanceOut {
        try await requestJSON("POST", path: "/contexts/\(encodePath(contextId))/ledger", body: req)
    }

    // MARK: - Blobs (upload/download/delete NEVER send Authorization)

    public func getBlobTickets(count: Int = 1) async throws -> BlobTicketsResponse {
        let clamped = min(max(count, 1), 10)
        return try await requestJSON("POST", path: "/blobs/tickets", body: BlobTicketsRequest(count: clamped))
    }

    /// Uploads raw sealed blob bytes WITHOUT an Authorization header.
    public func uploadBlob(ticket: String, sealedBytes: Data) async throws -> BlobUploadResponse {
        var req = try makeRequest(method: "PUT", path: "/blobs")
        req.setValue(ticket, forHTTPHeaderField: "x-blob-ticket")
        req.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")
        req.httpBody = sealedBytes
        let data = try await executeRaw(req, auth: false)
        return try HiPuppyJSON.makeDecoder().decode(BlobUploadResponse.self, from: data)
    }

    /// Downloads raw sealed blob bytes WITHOUT an Authorization header.
    public func downloadBlob(blobId: String) async throws -> Data {
        let req = try makeRequest(method: "GET", path: "/blobs/\(encodePath(blobId))")
        return try await executeRaw(req, auth: false)
    }

    /// Deletes a blob using its delete token WITHOUT an Authorization header.
    @discardableResult
    public func deleteBlob(blobId: String, deleteToken: String) async throws -> OkResponse {
        var req = try makeRequest(method: "DELETE", path: "/blobs/\(encodePath(blobId))")
        req.setValue(deleteToken, forHTTPHeaderField: "x-delete-token")
        let data = try await executeRaw(req, auth: false)
        return try HiPuppyJSON.makeDecoder().decode(OkResponse.self, from: data)
    }

    // MARK: - Safety

    @discardableResult
    public func createReport(_ req: ReportRequest) async throws -> OkResponse {
        try await requestJSON("POST", path: "/reports", body: req)
    }

    public func getModerationKey() async throws -> ModerationKeyResponse {
        try await getJSON("/moderation-key", auth: false)
    }

    // MARK: - HTTP Machinery

    private struct EmptyBody: Encodable, Sendable {}

    private func getJSON<Resp: Decodable>(_ path: String, auth: Bool = true) async throws -> Resp {
        let req = try makeRequest(method: "GET", path: path)
        let data = try await executeRaw(req, auth: auth)
        return try HiPuppyJSON.makeDecoder().decode(Resp.self, from: data)
    }

    private func requestJSON<Req: Encodable, Resp: Decodable>(
        _ method: String,
        path: String,
        body: Req,
        auth: Bool = true
    ) async throws -> Resp {
        var req = try makeRequest(method: method, path: path)
        req.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        req.httpBody = try HiPuppyJSON.makeEncoder().encode(body)
        let data = try await executeRaw(req, auth: auth)
        return try HiPuppyJSON.makeDecoder().decode(Resp.self, from: data)
    }

    private func deleteEmpty<Resp: Decodable>(_ path: String, auth: Bool = true) async throws -> Resp {
        let req = try makeRequest(method: "DELETE", path: path)
        let data = try await executeRaw(req, auth: auth)
        return try HiPuppyJSON.makeDecoder().decode(Resp.self, from: data)
    }

    private func makeRequest(method: String, path: String) throws -> URLRequest {
        guard let url = URL(string: "\(baseURL)\(path)") else {
            throw ApiError(code: "generic", status: 0, serverMessage: "Invalid URL: \(baseURL)\(path)")
        }
        var req = URLRequest(url: url)
        req.httpMethod = method
        return req
    }

    private func executeRaw(_ baseRequest: URLRequest, auth: Bool) async throws -> Data {
        let firstTokens = auth ? await tokenProvider.getTokens() : nil
        let firstReq = attachAuth(baseRequest, accessToken: firstTokens?.accessToken, auth: auth)
        let (status, data) = try await perform(firstReq)
        if (200...299).contains(status) {
            return data
        }

        if status == 401, auth, let firstTokens {
            if let refreshed = await singleFlightRefresh(failedAccessToken: firstTokens.accessToken) {
                let retryReq = attachAuth(baseRequest, accessToken: refreshed.accessToken, auth: true)
                let (retryStatus, retryData) = try await perform(retryReq)
                if (200...299).contains(retryStatus) {
                    return retryData
                }
                if retryStatus == 401 {
                    await tokenProvider.onSessionExpired()
                }
                throw parseError(status: retryStatus, data: retryData)
            } else {
                await tokenProvider.onSessionExpired()
            }
        }
        throw parseError(status: status, data: data)
    }

    private func singleFlightRefresh(failedAccessToken: String) async -> TokenPair? {
        if let existingTask = inflightRefresh {
            return await existingTask.value
        }

        let task = Task<TokenPair?, Never> { [weak self] in
            guard let self else { return nil }
            guard let current = await self.tokenProvider.getTokens() else { return nil }
            if current.accessToken != failedAccessToken {
                return current
            }
            do {
                let out = try await self.refresh(refreshToken: current.refreshToken)
                let updated = TokenPair(
                    accessToken: out.accessToken,
                    accessExpiresAt: out.accessExpiresAt,
                    refreshToken: out.refreshToken,
                    refreshExpiresAt: out.refreshExpiresAt
                )
                await self.tokenProvider.saveTokens(updated)
                return updated
            } catch {
                return nil
            }
        }
        inflightRefresh = task
        let result = await task.value
        inflightRefresh = nil
        return result
    }

    private func attachAuth(_ request: URLRequest, accessToken: String?, auth: Bool) -> URLRequest {
        guard auth, let accessToken, !accessToken.isEmpty else { return request }
        var copy = request
        copy.setValue("Bearer \(accessToken)", forHTTPHeaderField: "Authorization")
        return copy
    }

    private func perform(_ request: URLRequest) async throws -> (Int, Data) {
        let (data, response) = try await session.data(for: request)
        guard let http = response as? HTTPURLResponse else {
            throw URLError(.badServerResponse)
        }
        return (http.statusCode, data)
    }

    private func parseError(status: Int, data: Data) -> ApiError {
        let parsed = try? HiPuppyJSON.makeDecoder().decode(ApiErrorBody.self, from: data)
        let code: String
        if let err = parsed?.error, !err.isEmpty {
            code = err
        } else {
            switch status {
            case 401: code = "unauthorized"
            case 404: code = "not_found"
            case 413: code = "too_large"
            case 429: code = "rate_limited"
            case 500...599: code = "internal"
            default: code = "generic"
            }
        }
        let serverMsg = parsed?.message ?? String(data: data, encoding: .utf8) ?? ""
        return ApiError(code: code, status: status, serverMessage: serverMsg)
    }

    private func encodePath(_ segment: String) -> String {
        var allowed = CharacterSet.urlPathAllowed
        allowed.remove(charactersIn: "/?&=#+")
        return segment.addingPercentEncoding(withAllowedCharacters: allowed) ?? segment
    }

    private func buildQuery(_ params: [String: String?]) -> String {
        let items = params
            .compactMap { key, value -> URLQueryItem? in
                guard let value, !value.isEmpty else { return nil }
                return URLQueryItem(name: key, value: value)
            }
            .sorted { $0.name < $1.name }
        guard !items.isEmpty else { return "" }
        var comps = URLComponents()
        comps.queryItems = items
        return comps.percentEncodedQuery.map { "?\($0)" } ?? ""
    }
}
