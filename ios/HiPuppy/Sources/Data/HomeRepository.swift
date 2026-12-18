import Foundation

public struct HomeContextItem: Equatable, Sendable, Identifiable {
    public let context: ContextOut
    public let meta: ContextMetaPayload

    public var id: String { context.id }
}

public struct DecryptedRequest: Equatable, Sendable, Identifiable {
    public let raw: RequestOut
    public let message: String?

    public var id: String { raw.id }
}

public struct HomeSnapshot: Equatable, Sendable {
    public let contexts: [HomeContextItem]
    public let incomingRequestCount: Int
    public let notices: [NoticeOut]
}

public final class HomeRepository: Sendable {
    private let api: APIClient
    private let sessionManager: SessionManager

    public init(api: APIClient, sessionManager: SessionManager) {
        self.api = api
        self.sessionManager = sessionManager
    }

    public func loadHome() async throws -> HomeSnapshot {
        async let rawContextsTask = api.listContexts()
        async let requestsTask = api.listRequests()
        async let noticesTask = api.listNotices()

        let rawContexts = try await rawContextsTask
        let requests = try await requestsTask
        let notices = try await noticesTask

        var items: [HomeContextItem] = []
        items.reserveCapacity(rawContexts.count)
        for ctx in rawContexts {
            let meta = await decryptMetaSafe(ctx)
            items.append(HomeContextItem(context: ctx, meta: meta))
        }
        return HomeSnapshot(
            contexts: items,
            incomingRequestCount: requests.filter { $0.direction == "incoming" }.count,
            notices: notices
        )
    }

    private func decryptMetaSafe(_ ctx: ContextOut) async -> ContextMetaPayload {
        guard let sealed = ctx.sealedMeta else { return ContextMetaPayload() }
        do {
            let open = try await sessionManager.openContext(ctx)
            let json = try open.open(kind: "meta", entityId: ctx.id, sealed: sealed)
            return try HiPuppyJSON.decode(ContextMetaPayload.self, from: json)
        } catch {
            return ContextMetaPayload()
        }
    }

    public func loadRequests() async throws -> [DecryptedRequest] {
        let vault = try await sessionManager.requireVault()
        let rawList = try await api.listRequests()
        return rawList.map { req in
            let msg: String?
            if req.direction == "incoming", let sealed = req.sealedBody, !sealed.isEmpty {
                msg = (try? {
                    let bytes = try vault.openBox(purpose: "request", sealed: sealed)
                    guard let str = String(data: bytes, encoding: .utf8) else { return nil }
                    let payload = try HiPuppyJSON.decode(RequestBodyPayload.self, from: str)
                    return payload.message
                }()) ?? nil
            } else {
                msg = nil
            }
            return DecryptedRequest(raw: req, message: msg)
        }
    }

    public func lookupUser(username: String) async throws -> PersonOut {
        let clean = RuleValidator.normalizeUsername(username)
        let person = try await api.lookupUser(username: clean)
        let idJson = try HiPuppyJSON.encodeToString(person.publicIdentity)
        guard verifyIdentity(identityJson: idJson) else {
            throw CoreError.Signature
        }
        return person
    }

    public func sendRequest(partner: PersonOut, role: String, message: String?) async throws -> RequestOut {
        let trimmed = message?.trimmingCharacters(in: .whitespacesAndNewlines)
        let nonEmpty = (trimmed?.isEmpty == false) ? trimmed : nil
        let sealed: String?
        if let nonEmpty {
            let payloadJson = try HiPuppyJSON.encodeToString(RequestBodyPayload(v: 1, message: nonEmpty))
            sealed = try sealBox(
                recipientEnc: partner.publicIdentity.enc,
                purpose: "request",
                plaintext: Data(payloadJson.utf8)
            )
        } else {
            sealed = nil
        }
        return try await api.createRequest(
            CreateRequestBody(toUsername: partner.username, role: role, sealedBody: sealed)
        )
    }

    public func acceptRequest(
        _ request: RequestOut,
        tz: String = TimeZone.current.identifier
    ) async throws -> ContextOut {
        let vault = try await sessionManager.requireVault()
        guard let senderUsername = request.fromUsername else {
            throw CoreError.Malformed("Requester has no username")
        }
        let partner = try await lookupUser(username: senderUsername)
        let partnerIdentityJson = try HiPuppyJSON.encodeToString(partner.publicIdentity)
        let contextId = newId()
        let newCtx = try vault.newContext(contextId: contextId, partnerIdentityJson: partnerIdentityJson)
        let forMe = try HiPuppyJSON.decode(SealedContextKeyDto.self, from: newCtx.forMe)
        guard let forThemJson = newCtx.forThem else {
            throw CoreError.Malformed("Missing partner sealed key")
        }
        let forThem = try HiPuppyJSON.decode(SealedContextKeyDto.self, from: forThemJson)
        let created = try await api.acceptRequest(
            id: request.id,
            body: AcceptRequestBody(
                contextId: contextId,
                tz: tz,
                keyForMe: forMe,
                keyForThem: forThem
            )
        )
        await sessionManager.cacheOpenContext(contextId: contextId, coreContext: newCtx.key)
        return created
    }

    public func denyRequest(id: String) async throws {
        _ = try await api.denyRequest(id: id)
    }

    public func cancelRequest(id: String) async throws {
        _ = try await api.cancelRequest(id: id)
    }

    public func blockUser(username: String) async throws {
        _ = try await api.blockUser(username: RuleValidator.normalizeUsername(username))
    }

    public func dismissNotice(id: String) async throws {
        _ = try await api.dismissNotice(id: id)
    }

    public func createSolo(tz: String = TimeZone.current.identifier) async throws -> ContextOut {
        let vault = try await sessionManager.requireVault()
        let contextId = newId()
        let newCtx = try vault.newContext(contextId: contextId, partnerIdentityJson: nil)
        let keyDto = try HiPuppyJSON.decode(SealedContextKeyDto.self, from: newCtx.forMe)
        let created = try await api.createSoloContext(CreateSoloRequest(id: contextId, tz: tz, key: keyDto))
        await sessionManager.cacheOpenContext(contextId: contextId, coreContext: newCtx.key)
        return created
    }
}
