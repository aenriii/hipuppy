import Foundation

public struct AccountOverview: Equatable, Sendable {
    public let me: MeOut
    public let profile: ProfilePayload
    public let passkeys: [PasskeyOut]
    public let sessions: [SessionInfoDto]
    public let blocks: [String]
}

public final class SettingsRepository: Sendable {
    private let api: APIClient
    private let sessionManager: SessionManager
    private let reminders: any ReminderCoordinating
    private let pushManager: PushManager

    public init(
        api: APIClient,
        sessionManager: SessionManager,
        reminders: any ReminderCoordinating,
        pushManager: PushManager
    ) {
        self.api = api
        self.sessionManager = sessionManager
        self.reminders = reminders
        self.pushManager = pushManager
    }

    public func loadAccountOverview() async throws -> AccountOverview {
        async let meTask = api.getMe()
        async let passkeysTask = api.listPasskeys()
        async let sessionsTask = api.listSessions()
        async let blocksTask = api.listBlocks()

        let me = try await meTask
        let vault = try await sessionManager.requireVault()
        let profile: ProfilePayload
        if let sealed = me.sealedProfile,
           let pt = try? vault.openProfile(sealed: sealed),
           let decoded = try? HiPuppyJSON.decode(ProfilePayload.self, from: pt)
        {
            profile = decoded
        } else {
            profile = ProfilePayload()
        }

        if let username = me.username {
            await sessionManager.updateUsername(username)
        }
        return AccountOverview(
            me: me,
            profile: profile,
            passkeys: try await passkeysTask,
            sessions: try await sessionsTask,
            blocks: try await blocksTask
        )
    }

    public func saveProfile(_ profile: ProfilePayload) async throws {
        let vault = try await sessionManager.requireVault()
        let json = try HiPuppyJSON.encodeToString(profile)
        let sealed = vault.sealProfile(profileJson: json)
        _ = try await api.setProfile(sealedProfile: sealed)
    }

    public func updateUsername(_ newUsername: String) async throws {
        let clean = RuleValidator.normalizeUsername(newUsername)
        _ = try await api.setUsername(clean)
        await sessionManager.updateUsername(clean)
    }

    public func startAddPasskey() async throws -> PendingPasskeyCeremony {
        let start = try await api.addPasskeyStart()
        return PendingPasskeyCeremony(ceremony: start.ceremony, options: start.options)
    }

    public func finishAddPasskey(ceremony: String, result: PasskeyCeremonyResult) async throws {
        let res = try await api.addPasskeyFinish(ceremony: ceremony, credential: result.credentialJSON)
        if let prfFirst = result.prfFirst {
            let vault = try await sessionManager.requireVault()
            let wrap = vault.wrap(unlocker: .passkey, secret: prfFirst, credential: res.credential)
            _ = try? await api.putWrap(wrapJSON: wrap.json)
        }
    }

    public func removePasskey(id: String) async throws {
        _ = try await api.deletePasskey(id: id)
    }

    public func changePassword(newPassword: String, signOutOthers: Bool) async throws {
        let vault = try await sessionManager.requireVault()
        let reg = try await Task.detached(priority: .userInitiated) {
            try PasswordRegistration.start(password: newPassword)
        }.value

        let start = try await api.changePasswordStart(registrationRequest: reg.request())
        let (upload, wrapJSON) = try await Task.detached(priority: .userInitiated) {
            let fin = try reg.finish(registrationResponse: start.registrationResponse)
            let wrap = vault.wrap(unlocker: .password, secret: fin.exportKey, credential: nil)
            return (fin.message, wrap.json)
        }.value

        _ = try await api.changePasswordFinish(
            ceremony: start.ceremony,
            registrationUpload: upload,
            wrapJSON: wrapJSON,
            signOutOthers: signOutOthers
        )
    }

    public func endSession(sessionId: String) async throws {
        _ = try await api.endSession(id: sessionId)
    }

    public func rotateRecovery(newCode: RecoveryCode) async throws {
        let vault = try await sessionManager.requireVault()
        let (pk, recWrapJSON) = try await Task.detached(priority: .userInitiated) {
            // Produce the recovery wrap exclusively inside hipuppy-core.
            let bundleStr = try vault.accountBundle(
                username: "tmp_user",
                recovery: newCode,
                extraWraps: [],
                termsVersion: 1,
                platform: AuthRepository.platform
            )
            let bundle = try JSONValue.parse(bundleStr)
            guard let recWrap = bundle["wraps"]?.arrayValue?.first else {
                throw CoreError.Malformed("Missing recovery wrap")
            }
            return (newCode.authPublic(), try recWrap.toJSONString())
        }.value

        _ = try await api.rotateRecovery(recoveryPk: pk, wrapJSON: recWrapJSON)
    }

    public func unblockUser(username: String) async throws {
        _ = try await api.unblockUser(username: username)
    }

    public func deleteAccount(confirmUsername: String) async throws {
        _ = try await api.deleteMe(confirmUsername: confirmUsername)
        await pushManager.unregisterPushIfPossible()
        await reminders.clearAll()
        await sessionManager.clearSession()
    }

    /// Fetches `/me/export` and decrypts every sealed field locally into a pretty-printed JSON document.
    public func buildDecryptedExportJSON() async throws -> String {
        let raw = try await api.exportData()
        let vault = try await sessionManager.requireVault()

        let decryptedProfile: JSONValue
        if let sealed = raw.account.sealedProfile,
           let pt = try? vault.openProfile(sealed: sealed),
           let parsed = try? JSONValue.parse(pt)
        {
            decryptedProfile = parsed
        } else {
            decryptedProfile = .null
        }

        let decryptedRequests: [JSONValue] = raw.requests.map { req in
            let openedMsg: JSONValue
            if req.direction == "incoming",
               let sealed = req.sealedBody,
               let bytes = try? vault.openBox(purpose: "request", sealed: sealed),
               let str = String(data: bytes, encoding: .utf8),
               let parsed = try? JSONValue.parse(str)
            {
                openedMsg = parsed
            } else {
                openedMsg = .null
            }
            var obj: [String: JSONValue] = [
                "id": .string(req.id),
                "direction": .string(req.direction),
                "from_role": .string(req.fromRole),
                "status": .string(req.status),
                "created_at": .string(req.createdAt),
                "body": openedMsg,
            ]
            if let fu = req.fromUsername { obj["from_username"] = .string(fu) }
            if let tu = req.toUsername { obj["to_username"] = .string(tu) }
            return .object(obj)
        }

        var decryptedContexts: [JSONValue] = []
        for ctxExport in raw.contexts {
            let c = ctxExport.context
            let key = try? await sessionManager.openContext(c)

            func openJSON(kind: String, entityId: String, sealed: String?) -> JSONValue {
                guard let key, let sealed else { return .null }
                guard let pt = try? key.open(kind: kind, entityId: entityId, sealed: sealed),
                      let parsed = try? JSONValue.parse(pt)
                else {
                    return .string("<undecryptable>")
                }
                return parsed
            }

            let actionsArr: [JSONValue] = ctxExport.actions.map { a in
                let ruleVal = (try? HiPuppyJSON.encodeToString(a.rule)).flatMap { try? JSONValue.parse($0) } ?? .null
                return .object([
                    "id": .string(a.id),
                    "active": .bool(a.active),
                    "streak": .int(a.streak),
                    "rule": ruleVal,
                    "body": openJSON(kind: "action", entityId: a.id, sealed: a.sealedBody),
                ])
            }

            let completionsArr: [JSONValue] = ctxExport.completions.map { comp in
                var obj: [String: JSONValue] = [
                    "id": .string(comp.id),
                    "action_id": .string(comp.actionId),
                    "period_key": .string(comp.periodKey),
                    "points": .int(Int64(comp.points)),
                    "has_proof": .bool(comp.hasProof),
                    "created_at": .string(comp.createdAt),
                    "body": openJSON(kind: "completion", entityId: comp.id, sealed: comp.sealedBody),
                    "void_reason": openJSON(kind: "void", entityId: comp.id, sealed: comp.sealedVoidReason),
                ]
                if let va = comp.voidedAt { obj["voided_at"] = .string(va) }
                return .object(obj)
            }

            let rewardsArr: [JSONValue] = ctxExport.rewards.map { r in
                var obj: [String: JSONValue] = [
                    "id": .string(r.id),
                    "cost": .int(r.cost),
                    "claimed_count": .int(Int64(r.claimedCount)),
                    "active": .bool(r.active),
                    "body": openJSON(kind: "reward", entityId: r.id, sealed: r.sealedBody),
                ]
                if let mc = r.maxClaims { obj["max_claims"] = .int(Int64(mc)) }
                return .object(obj)
            }

            let redemptionsArr: [JSONValue] = ctxExport.redemptions.map { red in
                var obj: [String: JSONValue] = [
                    "id": .string(red.id),
                    "reward_id": .string(red.rewardId),
                    "cost": .int(red.cost),
                    "status": .string(red.status),
                    "created_at": .string(red.createdAt),
                    "body": openJSON(kind: "redemption", entityId: red.id, sealed: red.sealedBody),
                    "reason": openJSON(kind: "decline", entityId: red.id, sealed: red.sealedReason),
                ]
                if let ra = red.resolvedAt { obj["resolved_at"] = .string(ra) }
                return .object(obj)
            }

            let ledgerArr: [JSONValue] = ctxExport.ledger.map { entry in
                let note: JSONValue
                if entry.reason == "void", let refId = entry.refId {
                    note = openJSON(kind: "void", entityId: refId, sealed: entry.sealedNote)
                } else {
                    note = openJSON(kind: "ledger_note", entityId: c.id, sealed: entry.sealedNote)
                }
                var obj: [String: JSONValue] = [
                    "id": .string(entry.id),
                    "delta": .int(entry.delta),
                    "reason": .string(entry.reason),
                    "created_at": .string(entry.createdAt),
                    "note": note,
                ]
                if let r = entry.refId { obj["ref_id"] = .string(r) }
                return .object(obj)
            }

            let checkinsArr: [JSONValue] = ctxExport.checkins.map { ci in
                .object([
                    "id": .string(ci.id),
                    "account_id": .string(ci.accountId),
                    "created_at": .string(ci.createdAt),
                    "body": openJSON(kind: "checkin", entityId: ci.id, sealed: ci.sealedBody),
                ])
            }

            var ctxObj: [String: JSONValue] = [
                "id": .string(c.id),
                "role": .string(c.role),
                "status": .string(c.status),
                "tz": .string(c.tz),
                "balance": .int(c.balance),
                "created_at": .string(c.createdAt),
                "meta": openJSON(kind: "meta", entityId: c.id, sealed: c.sealedMeta),
                "limits": openJSON(kind: "limits", entityId: c.id, sealed: c.sealedLimits),
                "actions": .array(actionsArr),
                "completions": .array(completionsArr),
                "rewards": .array(rewardsArr),
                "redemptions": .array(redemptionsArr),
                "ledger": .array(ledgerArr),
                "checkins": .array(checkinsArr),
            ]
            if let partnerName = c.partner?.username {
                ctxObj["partner"] = .string(partnerName)
            }
            decryptedContexts.append(.object(ctxObj))
        }

        var accountObj: [String: JSONValue] = [
            "account_id": .string(raw.account.accountId),
            "created_at": .string(raw.account.createdAt),
            "profile": decryptedProfile,
        ]
        if let u = raw.account.username { accountObj["username"] = .string(u) }

        let sessionsArr: [JSONValue] = raw.sessions.map { s in
            .object([
                "id": .string(s.id),
                "platform": .string(s.platform),
                "current": .bool(s.current),
                "created_at": .string(s.createdAt),
                "last_seen_at": .string(s.lastSeenAt),
            ])
        }

        let doc: JSONValue = .object([
            "format": .string("hipuppy-export-decrypted-v1"),
            "exported_at": .string(raw.exportedAt),
            "account": .object(accountObj),
            "sessions": .array(sessionsArr),
            "blocked": .array(raw.blocked.map { .string($0) }),
            "requests": .array(decryptedRequests),
            "contexts": .array(decryptedContexts),
        ])
        return try doc.toJSONString(pretty: true)
    }
}
