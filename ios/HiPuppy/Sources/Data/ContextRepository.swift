import Foundation

public struct DecryptedAction: Equatable, Sendable, Identifiable {
    public let raw: ActionOut
    public let body: ActionBodyPayload
    public var id: String { raw.id }
}

public struct DecryptedCompletion: Equatable, Sendable, Identifiable {
    public let raw: CompletionOut
    public let body: CompletionBodyPayload?
    public let voidReason: String?
    public var id: String { raw.id }
}

public struct DecryptedReward: Equatable, Sendable, Identifiable {
    public let raw: RewardOut
    public let body: RewardBodyPayload
    public var id: String { raw.id }
}

public struct DecryptedRedemption: Equatable, Sendable, Identifiable {
    public let raw: RedemptionOut
    public let body: RedemptionBodyPayload?
    public let reason: String?
    public var id: String { raw.id }
}

public struct DecryptedLedgerEntry: Equatable, Sendable, Identifiable {
    public let raw: LedgerOut
    public let note: String?
    public var id: String { raw.id }
}

public struct DecryptedCheckIn: Equatable, Sendable, Identifiable {
    public let raw: CheckInOut
    public let body: CheckInBodyPayload
    public var id: String { raw.id }
}

public struct ContextSnapshot: Equatable, Sendable {
    public let context: ContextOut
    public let meta: ContextMetaPayload
    public let limits: LimitsPayload
    public let actions: [DecryptedAction]
    public let completions: [DecryptedCompletion]
    public let rewards: [DecryptedReward]
    public let redemptions: [DecryptedRedemption]
    public let ledger: [DecryptedLedgerEntry]
    public let checkins: [DecryptedCheckIn]
}

public final class ContextRepository: Sendable {
    private let api: APIClient
    private let sessionManager: SessionManager
    private let reminders: any ReminderCoordinating

    public init(
        api: APIClient,
        sessionManager: SessionManager,
        reminders: any ReminderCoordinating
    ) {
        self.api = api
        self.sessionManager = sessionManager
        self.reminders = reminders
    }

    public func loadContext(contextId: String) async throws -> ContextSnapshot {
        async let ctxTask = api.getContext(id: contextId)
        async let actionsTask = api.listActions(contextId: contextId)
        async let completionsTask = api.listCompletions(contextId: contextId)
        async let rewardsTask = api.listRewards(contextId: contextId)
        async let redemptionsTask = api.listRedemptions(contextId: contextId, limit: 100)
        async let ledgerTask = api.listLedger(contextId: contextId, limit: 100)
        async let checkinsTask = api.listCheckins(contextId: contextId, limit: 50)

        let ctx = try await ctxTask
        let key = try await sessionManager.openContext(ctx)

        let meta = decryptMeta(key: key, ctx: ctx)
        let limits = decryptLimits(key: key, ctx: ctx)

        let rawActions = try await actionsTask
        let actions: [DecryptedAction] = rawActions.map { a in
            let body = openPayload(key: key, kind: "action", entityId: a.id, sealed: a.sealedBody, as: ActionBodyPayload.self)
                ?? ActionBodyPayload(v: 1, title: "?")
            return DecryptedAction(raw: a, body: body)
        }

        let rawCompletions = try await completionsTask
        let completions: [DecryptedCompletion] = rawCompletions.map { c in
            let body = c.sealedBody.flatMap {
                openPayload(key: key, kind: "completion", entityId: c.id, sealed: $0, as: CompletionBodyPayload.self)
            }
            let voidReason = c.sealedVoidReason.flatMap {
                openPayload(key: key, kind: "void", entityId: c.id, sealed: $0, as: ReasonBodyPayload.self)?.reason
            }
            return DecryptedCompletion(raw: c, body: body, voidReason: voidReason)
        }

        let rawRewards = try await rewardsTask
        let rewards: [DecryptedReward] = rawRewards.map { r in
            let body = openPayload(key: key, kind: "reward", entityId: r.id, sealed: r.sealedBody, as: RewardBodyPayload.self)
                ?? RewardBodyPayload(v: 1, title: "?")
            return DecryptedReward(raw: r, body: body)
        }

        let rawRedemptions = try await redemptionsTask
        let redemptions: [DecryptedRedemption] = rawRedemptions.map { red in
            let body = red.sealedBody.flatMap {
                openPayload(key: key, kind: "redemption", entityId: red.id, sealed: $0, as: RedemptionBodyPayload.self)
            }
            let reason = red.sealedReason.flatMap {
                openPayload(key: key, kind: "decline", entityId: red.id, sealed: $0, as: ReasonBodyPayload.self)?.reason
            }
            return DecryptedRedemption(raw: red, body: body, reason: reason)
        }

        let rawLedger = try await ledgerTask
        let ledger: [DecryptedLedgerEntry] = rawLedger.map { entry in
            let note: String? = entry.sealedNote.flatMap { sealed in
                if entry.reason == "void", let refId = entry.refId {
                    return openPayload(key: key, kind: "void", entityId: refId, sealed: sealed, as: ReasonBodyPayload.self)?.reason
                }
                return openPayload(key: key, kind: "ledger_note", entityId: ctx.id, sealed: sealed, as: LedgerNotePayload.self)?.note
                    ?? openPayload(key: key, kind: "ledger_note", entityId: entry.id, sealed: sealed, as: LedgerNotePayload.self)?.note
            }
            return DecryptedLedgerEntry(raw: entry, note: note)
        }

        let rawCheckins = try await checkinsTask
        let checkins: [DecryptedCheckIn] = rawCheckins.compactMap { ci in
            guard let body = openPayload(key: key, kind: "checkin", entityId: ci.id, sealed: ci.sealedBody, as: CheckInBodyPayload.self) else {
                return nil
            }
            return DecryptedCheckIn(raw: ci, body: body)
        }

        await syncRemindersForActions(ctx: ctx, actions: actions)

        return ContextSnapshot(
            context: ctx,
            meta: meta,
            limits: limits,
            actions: actions,
            completions: completions,
            rewards: rewards,
            redemptions: redemptions,
            ledger: ledger,
            checkins: checkins
        )
    }

    private func syncRemindersForActions(ctx: ContextOut, actions: [DecryptedAction]) async {
        if ctx.isPaused || ctx.status != "active" {
            await reminders.clearContextReminders(contextId: ctx.id)
            return
        }
        let list: [ScheduledReminder] = actions
            .filter { $0.raw.active }
            .flatMap { act in
                act.body.reminders.map { hhmm in
                    ScheduledReminder(contextId: ctx.id, actionId: act.raw.id, time: hhmm)
                }
            }
        await reminders.syncContextReminders(contextId: ctx.id, reminders: list)
    }

    // MARK: - Actions

    public func createAction(
        context: ContextOut,
        rule: ActionRule,
        body: ActionBodyPayload
    ) async throws -> DecryptedAction {
        let key = try await sessionManager.openContext(context)
        let id = newId()
        let sealed = key.seal(kind: "action", entityId: id, json: try HiPuppyJSON.encodeToString(body))
        let out = try await api.createAction(
            contextId: context.id,
            req: CreateActionRequest(id: id, rule: rule, sealedBody: sealed)
        )
        return DecryptedAction(raw: out, body: body)
    }

    public func updateAction(
        context: ContextOut,
        actionId: String,
        rule: ActionRule?,
        body: ActionBodyPayload?,
        active: Bool?
    ) async throws -> DecryptedAction {
        let key = try await sessionManager.openContext(context)
        let sealed = try body.map {
            key.seal(kind: "action", entityId: actionId, json: try HiPuppyJSON.encodeToString($0))
        }
        let out = try await api.updateAction(
            contextId: context.id,
            actionId: actionId,
            req: UpdateActionRequest(rule: rule, sealedBody: sealed, active: active)
        )
        let resolvedBody = body
            ?? openPayload(key: key, kind: "action", entityId: actionId, sealed: out.sealedBody, as: ActionBodyPayload.self)
            ?? ActionBodyPayload(v: 1, title: "?")
        return DecryptedAction(raw: out, body: resolvedBody)
    }

    public func deleteAction(contextId: String, actionId: String) async throws {
        _ = try await api.deleteAction(contextId: contextId, actionId: actionId)
    }

    public func loadActionHistory(contextId: String, actionId: String) async throws -> [ActionCloseOut] {
        try await api.actionHistory(contextId: contextId, actionId: actionId)
    }

    // MARK: - Completions & Proof Blobs

    public func claimAction(
        context: ContextOut,
        actionId: String,
        note: String?,
        photoJpegData: Data?
    ) async throws -> CreateCompletionResponse {
        let key = try await sessionManager.openContext(context)
        let completionId = newId()
        var proofRefs: [BlobRef] = []

        if let photoData = photoJpegData {
            let maxBytes = blobMaxBytes()
            if UInt64(photoData.count) > maxBytes {
                throw PhotoTooLargeError()
            }
            let ticketsResp = try await api.getBlobTickets(count: 1)
            guard let ticket = ticketsResp.tickets.first else {
                throw ApiError(code: "generic", status: 0, serverMessage: "No blob tickets returned")
            }
            let sealedBlob = try await Task.detached(priority: .userInitiated) {
                try blobSeal(data: photoData)
            }.value
            let uploaded = try await api.uploadBlob(ticket: ticket, sealedBytes: sealedBlob.sealed)
            await sessionManager.putCachedBlob(blobId: uploaded.id, plaintext: photoData)
            proofRefs.append(
                BlobRef(
                    id: uploaded.id,
                    key: sealedBlob.key,
                    deleteToken: uploaded.deleteToken,
                    mime: "image/jpeg",
                    len: UInt64(photoData.count)
                )
            )
        }

        let trimmed = note?.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanNote = (trimmed?.isEmpty == false) ? trimmed : nil
        let sealedBody: String?
        if cleanNote != nil || !proofRefs.isEmpty {
            let payload = CompletionBodyPayload(v: 1, note: cleanNote, proof: proofRefs)
            sealedBody = key.seal(kind: "completion", entityId: completionId, json: try HiPuppyJSON.encodeToString(payload))
        } else {
            sealedBody = nil
        }

        return try await api.createCompletion(
            contextId: context.id,
            req: CreateCompletionRequest(
                id: completionId,
                actionId: actionId,
                sealedBody: sealedBody,
                hasProof: !proofRefs.isEmpty
            )
        )
    }

    public func voidCompletion(context: ContextOut, completionId: String, reason: String?) async throws -> Int64 {
        let key = try await sessionManager.openContext(context)
        let trimmed = reason?.trimmingCharacters(in: .whitespacesAndNewlines)
        let clean = (trimmed?.isEmpty == false) ? trimmed : nil
        let sealed = try clean.map {
            key.seal(
                kind: "void",
                entityId: completionId,
                json: try HiPuppyJSON.encodeToString(ReasonBodyPayload(v: 1, reason: $0))
            )
        }
        return try await api.voidCompletion(contextId: context.id, completionId: completionId, sealedReason: sealed).balance
    }

    public func loadBlobImage(ref: BlobRef) async throws -> Data {
        if let cached = await sessionManager.getCachedBlob(blobId: ref.id) {
            return cached
        }
        let sealed = try await api.downloadBlob(blobId: ref.id)
        let keyStr = ref.key
        let plain = try await Task.detached(priority: .userInitiated) {
            try blobOpen(key: keyStr, sealed: sealed)
        }.value
        await sessionManager.putCachedBlob(blobId: ref.id, plaintext: plain)
        return plain
    }

    // MARK: - Rewards & Redemptions

    public func createReward(
        context: ContextOut,
        cost: Int64,
        maxClaims: Int?,
        body: RewardBodyPayload
    ) async throws -> DecryptedReward {
        let key = try await sessionManager.openContext(context)
        let id = newId()
        let sealed = key.seal(kind: "reward", entityId: id, json: try HiPuppyJSON.encodeToString(body))
        let out = try await api.createReward(
            contextId: context.id,
            req: CreateRewardRequest(id: id, cost: cost, maxClaims: maxClaims, sealedBody: sealed)
        )
        return DecryptedReward(raw: out, body: body)
    }

    public func updateReward(
        context: ContextOut,
        rewardId: String,
        cost: Int64,
        maxClaims: Int?,
        body: RewardBodyPayload,
        active: Bool
    ) async throws -> DecryptedReward {
        let key = try await sessionManager.openContext(context)
        let sealed = key.seal(kind: "reward", entityId: rewardId, json: try HiPuppyJSON.encodeToString(body))
        let out = try await api.updateReward(
            contextId: context.id,
            rewardId: rewardId,
            req: UpdateRewardRequest(
                cost: cost,
                maxClaimsPresent: true,
                maxClaims: maxClaims,
                sealedBody: sealed,
                active: active
            )
        )
        return DecryptedReward(raw: out, body: body)
    }

    public func deleteReward(contextId: String, rewardId: String) async throws {
        _ = try await api.deleteReward(contextId: contextId, rewardId: rewardId)
    }

    public func redeemReward(context: ContextOut, rewardId: String, note: String? = nil) async throws -> CreateRedemptionResponse {
        let key = try await sessionManager.openContext(context)
        let id = newId()
        let trimmed = note?.trimmingCharacters(in: .whitespacesAndNewlines)
        let clean = (trimmed?.isEmpty == false) ? trimmed : nil
        let sealed = try clean.map {
            key.seal(
                kind: "redemption",
                entityId: id,
                json: try HiPuppyJSON.encodeToString(RedemptionBodyPayload(v: 1, note: $0))
            )
        }
        return try await api.createRedemption(
            contextId: context.id,
            req: CreateRedemptionRequest(id: id, rewardId: rewardId, sealedBody: sealed)
        )
    }

    public func fulfillRedemption(contextId: String, redemptionId: String) async throws {
        _ = try await api.fulfillRedemption(contextId: contextId, redemptionId: redemptionId)
    }

    public func declineRedemption(context: ContextOut, redemptionId: String, reason: String?) async throws -> Int64 {
        let key = try await sessionManager.openContext(context)
        let trimmed = reason?.trimmingCharacters(in: .whitespacesAndNewlines)
        let clean = (trimmed?.isEmpty == false) ? trimmed : nil
        let sealed = try clean.map {
            key.seal(
                kind: "decline",
                entityId: redemptionId,
                json: try HiPuppyJSON.encodeToString(ReasonBodyPayload(v: 1, reason: $0))
            )
        }
        return try await api.declineRedemption(contextId: context.id, redemptionId: redemptionId, sealedReason: sealed).balance
    }

    // MARK: - Manual points

    public func adjustPoints(context: ContextOut, delta: Int64, note: String?) async throws -> Int64 {
        let key = try await sessionManager.openContext(context)
        let trimmed = note?.trimmingCharacters(in: .whitespacesAndNewlines)
        let clean = (trimmed?.isEmpty == false) ? trimmed : nil
        let sealed = try clean.map {
            key.seal(
                kind: "ledger_note",
                entityId: context.id,
                json: try HiPuppyJSON.encodeToString(LedgerNotePayload(v: 1, note: $0))
            )
        }
        return try await api.adjustLedger(
            contextId: context.id,
            req: AdjustLedgerRequest(delta: delta, sealedNote: sealed, idempotencyKey: newId())
        ).balance
    }

    // MARK: - Meta & Limits (optimistic concurrency with 409 stale retry)

    public func updateMeta(
        contextId: String,
        transform: @Sendable (ContextMetaPayload) -> ContextMetaPayload
    ) async throws -> (ContextMetaPayload, Int) {
        var ctx = try await api.getContext(id: contextId)
        let key = try await sessionManager.openContext(ctx)
        for attempt in 0..<3 {
            let current = decryptMeta(key: key, ctx: ctx)
            let updated = transform(current)
            let sealed = key.seal(kind: "meta", entityId: ctx.id, json: try HiPuppyJSON.encodeToString(updated))
            do {
                let res = try await api.setMeta(contextId: ctx.id, sealed: sealed, baseVersion: ctx.metaVersion)
                return (updated, res.version)
            } catch let err as ApiError where err.status == 409 && err.code == "stale" && attempt < 2 {
                ctx = try await api.getContext(id: contextId)
            }
        }
        throw ApiError(code: "stale", status: 409, serverMessage: "Could not save meta after retries")
    }

    public func updateTimezone(contextId: String, tz: String) async throws {
        _ = try await api.setTz(contextId: contextId, tz: tz)
    }

    public func updateLimits(
        contextId: String,
        transform: @Sendable (LimitsPayload) -> LimitsPayload
    ) async throws -> (LimitsPayload, Int) {
        var ctx = try await api.getContext(id: contextId)
        let key = try await sessionManager.openContext(ctx)
        for attempt in 0..<3 {
            let current = decryptLimits(key: key, ctx: ctx)
            let updated = transform(current)
            let sealed = key.seal(kind: "limits", entityId: ctx.id, json: try HiPuppyJSON.encodeToString(updated))
            do {
                let res = try await api.setLimits(contextId: ctx.id, sealed: sealed, baseVersion: ctx.limitsVersion)
                return (updated, res.version)
            } catch let err as ApiError where err.status == 409 && err.code == "stale" && attempt < 2 {
                ctx = try await api.getContext(id: contextId)
            }
        }
        throw ApiError(code: "stale", status: 409, serverMessage: "Could not save limits after retries")
    }

    public func ackLimits(contextId: String, version: Int) async throws {
        do {
            _ = try await api.ackLimits(contextId: contextId, version: version)
        } catch let err as ApiError where err.status == 409 && err.code == "stale" {
            let refreshed = try await api.getContext(id: contextId)
            _ = try await api.ackLimits(contextId: contextId, version: refreshed.limitsVersion)
        }
    }

    // MARK: - Check-ins, Pause/Resume, Safety Number, Report, Leave

    public func addCheckIn(context: ContextOut, mood: Mood, note: String?) async throws {
        let key = try await sessionManager.openContext(context)
        let id = newId()
        let trimmed = note?.trimmingCharacters(in: .whitespacesAndNewlines)
        let clean = (trimmed?.isEmpty == false) ? trimmed : nil
        let payload = CheckInBodyPayload(v: 1, mood: mood, note: clean)
        let sealed = key.seal(kind: "checkin", entityId: id, json: try HiPuppyJSON.encodeToString(payload))
        _ = try await api.addCheckin(contextId: context.id, req: CheckInCreateRequest(id: id, sealedBody: sealed))
    }

    public func pauseContext(contextId: String) async throws {
        _ = try await api.pauseContext(contextId: contextId)
        await reminders.clearContextReminders(contextId: contextId)
    }

    public func resumeContext(contextId: String) async throws {
        _ = try await api.resumeContext(contextId: contextId)
    }

    public func leaveContext(contextId: String) async throws {
        _ = try await api.leaveContext(id: contextId)
        await reminders.clearContextReminders(contextId: contextId)
        await sessionManager.evictContext(contextId: contextId)
    }

    public func computeSafetyNumber(context: ContextOut) async -> String? {
        guard let partner = context.partner else { return nil }
        guard let vault = try? await sessionManager.requireVault() else { return nil }
        guard let partnerJson = try? HiPuppyJSON.encodeToString(partner.publicIdentity) else { return nil }
        return try? safetyNumber(identityAJson: vault.publicIdentity(), identityBJson: partnerJson)
    }

    public func submitReport(
        snapshot: ContextSnapshot,
        category: String,
        includeRecentHistory: Bool,
        extraNote: String?
    ) async throws {
        let username = snapshot.context.partner?.username
        let modKey = (try? await api.getModerationKey().key) ?? nil
        let trimmedNote = extraNote?.trimmingCharacters(in: .whitespacesAndNewlines)
        let hasNote = trimmedNote?.isEmpty == false

        let sealedEvidence: String?
        if let modKey, includeRecentHistory || hasNote {
            var dict: [String: JSONValue] = ["category": .string(category)]
            if let trimmedNote, !trimmedNote.isEmpty {
                dict["note"] = .string(trimmedNote)
            }
            if includeRecentHistory {
                dict["context_id"] = .string(snapshot.context.id)
                dict["actions"] = .array(snapshot.actions.prefix(20).map { a in
                    var obj: [String: JSONValue] = ["title": .string(a.body.title)]
                    if let d = a.body.description { obj["description"] = .string(d) }
                    return .object(obj)
                })
                dict["recent_completions"] = .array(snapshot.completions.prefix(20).map { c in
                    var obj: [String: JSONValue] = ["created_at": .string(c.raw.createdAt)]
                    if let n = c.body?.note { obj["note"] = .string(n) }
                    if let vr = c.voidReason { obj["void_reason"] = .string(vr) }
                    return .object(obj)
                })
                dict["recent_checkins"] = .array(snapshot.checkins.prefix(10).map { ci in
                    var obj: [String: JSONValue] = [
                        "created_at": .string(ci.raw.createdAt),
                        "mood": .string(ci.body.mood.rawValue),
                    ]
                    if let n = ci.body.note { obj["note"] = .string(n) }
                    return .object(obj)
                })
            }
            let evidenceStr = try JSONValue.object(dict).toJSONString()
            sealedEvidence = try sealBox(
                recipientEnc: modKey,
                purpose: "report",
                plaintext: Data(evidenceStr.utf8)
            )
        } else {
            sealedEvidence = nil
        }

        _ = try await api.createReport(
            ReportRequest(username: username, category: category, sealedEvidence: sealedEvidence)
        )
    }

    // MARK: - Helpers

    private func decryptMeta(key: Context, ctx: ContextOut) -> ContextMetaPayload {
        guard let sealed = ctx.sealedMeta else { return ContextMetaPayload() }
        return openPayload(key: key, kind: "meta", entityId: ctx.id, sealed: sealed, as: ContextMetaPayload.self)
            ?? ContextMetaPayload()
    }

    private func decryptLimits(key: Context, ctx: ContextOut) -> LimitsPayload {
        guard let sealed = ctx.sealedLimits else { return LimitsPayload() }
        return openPayload(key: key, kind: "limits", entityId: ctx.id, sealed: sealed, as: LimitsPayload.self)
            ?? LimitsPayload()
    }

    private func openPayload<T: Decodable>(
        key: Context,
        kind: String,
        entityId: String,
        sealed: String,
        as type: T.Type
    ) -> T? {
        guard let pt = try? key.open(kind: kind, entityId: entityId, sealed: sealed) else {
            return nil
        }
        return try? HiPuppyJSON.decode(T.self, from: pt)
    }
}
