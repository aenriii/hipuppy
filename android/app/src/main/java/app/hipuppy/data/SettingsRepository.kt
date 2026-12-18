package app.hipuppy.data

import app.hipuppy.api.ApiClient
import app.hipuppy.api.OAuthLinkRequest
import app.hipuppy.api.HiPuppyJson
import app.hipuppy.api.MeOut
import app.hipuppy.api.PasskeyOut
import app.hipuppy.api.ProfilePayload
import app.hipuppy.api.SessionInfoDto
import app.hipuppy.reminders.ReminderCoordinator
import app.hipuppy.session.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import uniffi.hipuppy_core.PasswordRegistration
import uniffi.hipuppy_core.RecoveryCode
import uniffi.hipuppy_core.UnlockerKind

data class AccountOverview(
    val me: MeOut,
    val profile: ProfilePayload,
    val passkeys: List<PasskeyOut>,
    val sessions: List<SessionInfoDto>,
    val blocks: List<String>,
)

class SettingsRepository(
    private val api: ApiClient,
    private val sessionManager: SessionManager,
    private val reminders: ReminderCoordinator,
) {
    @OptIn(ExperimentalSerializationApi::class)
    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
        explicitNulls = false
    }

    suspend fun loadAccountOverview(): AccountOverview {
        val me = api.getMe()
        val vault = sessionManager.requireVault()
        val profile = me.sealedProfile?.let { sealed ->
            runCatching {
                val pt = vault.openProfile(sealed)
                HiPuppyJson.decodeFromString(ProfilePayload.serializer(), pt)
            }.getOrNull()
        } ?: ProfilePayload()

        me.username?.let { sessionManager.updateUsername(it) }
        val passkeys = api.listPasskeys()
        val sessions = api.listSessions()
        val blocks = api.listBlocks()
        return AccountOverview(me = me, profile = profile, passkeys = passkeys, sessions = sessions, blocks = blocks)
    }

    suspend fun saveProfile(profile: ProfilePayload) {
        val vault = sessionManager.requireVault()
        val json = HiPuppyJson.encodeToString(ProfilePayload.serializer(), profile)
        val sealed = vault.sealProfile(json)
        api.setProfile(sealed)
    }

    suspend fun updateUsername(newUsername: String) {
        val clean = RuleValidator.normalizeUsername(newUsername)
        api.setUsername(clean)
        sessionManager.updateUsername(clean)
    }

    suspend fun startAddPasskey(): PendingPasskeyCeremony {
        val start = api.addPasskeyStart()
        return PendingPasskeyCeremony(
            ceremony = start.ceremony,
            publicKeyRequestJson = AuthRepository.buildCredentialManagerRequestJson(start.options),
        )
    }

    suspend fun finishAddPasskey(ceremony: String, credentialResponseJson: String) {
        val parsed = AuthRepository.parsePasskeyResponse(credentialResponseJson)
        val res = api.addPasskeyFinish(ceremony, parsed.credentialJson)
        if (parsed.prfFirst != null) {
            val vault = sessionManager.requireVault()
            val wrap = vault.wrap(UnlockerKind.PASSKEY, parsed.prfFirst, res.credential)
            runCatching { api.putWrap(wrap.json) }
        }
    }

    suspend fun removePasskey(id: String) {
        api.deletePasskey(id)
    }

    suspend fun linkGoogle(idToken: String) {
        api.linkOauth(OAuthLinkRequest(provider = "google", idToken = idToken))
    }

    suspend fun linkDiscord(code: String, codeVerifier: String, redirectUri: String) {
        api.linkOauth(OAuthLinkRequest(provider = "discord", code = code, codeVerifier = codeVerifier, redirectUri = redirectUri))
    }

    suspend fun unlinkOauth(provider: String) {
        api.unlinkOauth(provider)
    }

    suspend fun changePassword(newPassword: String, signOutOthers: Boolean) {
        val vault = sessionManager.requireVault()
        val reg = withContext(Dispatchers.Default) { PasswordRegistration.start(newPassword) }
        val start = api.changePasswordStart(reg.request())
        val (upload, wrapJson) = withContext(Dispatchers.Default) {
            val fin = reg.finish(start.registrationResponse)
            val wrap = vault.wrap(UnlockerKind.PASSWORD, fin.exportKey, null)
            fin.message to wrap.json
        }
        api.changePasswordFinish(
            ceremony = start.ceremony,
            registrationUpload = upload,
            wrapJson = wrapJson,
            signOutOthers = signOutOthers,
        )
    }

    suspend fun endSession(sessionId: String) {
        api.endSession(sessionId)
    }

    suspend fun rotateRecovery(newCode: RecoveryCode) {
        val vault = sessionManager.requireVault()
        val (pk, wrapJson) = withContext(Dispatchers.Default) {
            // Re-extract secret via accountBundle trick or wrap directly?
            // Wait: Vault.accountBundle produces the recovery wrap!
            // Extract recovery wrap from accountBundle JSON so we never touch crypto in Kotlin.
            val bundleStr = vault.accountBundle("tmp_user", newCode, emptyList(), 1, "android")
            val bundle = HiPuppyJson.parseToJsonElement(bundleStr) as kotlinx.serialization.json.JsonObject
            val wraps = bundle["wraps"] as kotlinx.serialization.json.JsonArray
            val recWrap = wraps.first().toString()
            newCode.authPublic() to recWrap
        }
        api.rotateRecovery(pk, wrapJson)
    }

    suspend fun unblockUser(username: String) {
        api.unblockUser(username)
    }

    suspend fun deleteAccount(confirmUsername: String) {
        api.deleteMe(confirmUsername)
        runCatching { reminders.clearAll() }
        sessionManager.clearSession()
    }

    /**
     * Fetches `/me/export` and decrypts every sealed field locally into a readable JSON document.
     */
    suspend fun buildDecryptedExportJson(): String {
        val raw = api.exportData()
        val vault = sessionManager.requireVault()

        val decryptedProfile: JsonElement = raw.account.sealedProfile?.let { sealed ->
            runCatching { HiPuppyJson.parseToJsonElement(vault.openProfile(sealed)) }.getOrNull()
        } ?: JsonNull

        val decryptedRequests = buildJsonArray {
            raw.requests.forEach { req ->
                val openedMsg: JsonElement = if (req.direction == "incoming" && req.sealedBody != null) {
                    runCatching {
                        val pt = vault.openBox("request", req.sealedBody).decodeToString()
                        HiPuppyJson.parseToJsonElement(pt)
                    }.getOrNull() ?: JsonNull
                } else {
                    JsonNull
                }
                add(buildJsonObject {
                    put("id", req.id)
                    put("direction", req.direction)
                    req.fromUsername?.let { put("from_username", it) }
                    req.toUsername?.let { put("to_username", it) }
                    put("from_role", req.fromRole)
                    put("status", req.status)
                    put("created_at", req.createdAt)
                    put("body", openedMsg)
                })
            }
        }

        val decryptedContexts = buildJsonArray {
            for (ctxExport in raw.contexts) {
                val c = ctxExport.context
                val key = runCatching { sessionManager.openContext(c) }.getOrNull()

                fun openJson(kind: String, entityId: String, sealed: String?): JsonElement {
                    if (key == null || sealed == null) return JsonNull
                    return runCatching {
                        HiPuppyJson.parseToJsonElement(key.open(kind, entityId, sealed))
                    }.getOrDefault(JsonPrimitive("<undecryptable>"))
                }

                add(buildJsonObject {
                    put("id", c.id)
                    put("role", c.role)
                    c.partner?.username?.let { put("partner", it) }
                    put("status", c.status)
                    put("tz", c.tz)
                    put("balance", c.balance)
                    put("created_at", c.createdAt)
                    put("meta", openJson("meta", c.id, c.sealedMeta))
                    put("limits", openJson("limits", c.id, c.sealedLimits))
                    put("actions", buildJsonArray {
                        ctxExport.actions.forEach { a ->
                            add(buildJsonObject {
                                put("id", a.id)
                                put("active", a.active)
                                put("streak", a.streak)
                                put("rule", HiPuppyJson.parseToJsonElement(HiPuppyJson.encodeToString(a.rule)))
                                put("body", openJson("action", a.id, a.sealedBody))
                            })
                        }
                    })
                    put("completions", buildJsonArray {
                        ctxExport.completions.forEach { comp ->
                            add(buildJsonObject {
                                put("id", comp.id)
                                put("action_id", comp.actionId)
                                put("period_key", comp.periodKey)
                                put("points", comp.points)
                                put("has_proof", comp.hasProof)
                                put("created_at", comp.createdAt)
                                comp.voidedAt?.let { put("voided_at", it) }
                                put("body", openJson("completion", comp.id, comp.sealedBody))
                                put("void_reason", openJson("void", comp.id, comp.sealedVoidReason))
                            })
                        }
                    })
                    put("rewards", buildJsonArray {
                        ctxExport.rewards.forEach { r ->
                            add(buildJsonObject {
                                put("id", r.id)
                                put("cost", r.cost)
                                r.maxClaims?.let { put("max_claims", it) }
                                put("claimed_count", r.claimedCount)
                                put("active", r.active)
                                put("body", openJson("reward", r.id, r.sealedBody))
                            })
                        }
                    })
                    put("redemptions", buildJsonArray {
                        ctxExport.redemptions.forEach { red ->
                            add(buildJsonObject {
                                put("id", red.id)
                                put("reward_id", red.rewardId)
                                put("cost", red.cost)
                                put("status", red.status)
                                put("created_at", red.createdAt)
                                red.resolvedAt?.let { put("resolved_at", it) }
                                put("body", openJson("redemption", red.id, red.sealedBody))
                                put("reason", openJson("decline", red.id, red.sealedReason))
                            })
                        }
                    })
                    put("ledger", buildJsonArray {
                        ctxExport.ledger.forEach { entry ->
                            val note = if (entry.reason == "void" && entry.refId != null) {
                                openJson("void", entry.refId, entry.sealedNote)
                            } else {
                                openJson("ledger_note", c.id, entry.sealedNote)
                            }
                            add(buildJsonObject {
                                put("id", entry.id)
                                put("delta", entry.delta)
                                put("reason", entry.reason)
                                entry.refId?.let { put("ref_id", it) }
                                put("created_at", entry.createdAt)
                                put("note", note)
                            })
                        }
                    })
                    put("checkins", buildJsonArray {
                        ctxExport.checkins.forEach { ci ->
                            add(buildJsonObject {
                                put("id", ci.id)
                                put("account_id", ci.accountId)
                                put("created_at", ci.createdAt)
                                put("body", openJson("checkin", ci.id, ci.sealedBody))
                            })
                        }
                    })
                })
            }
        }

        val doc = buildJsonObject {
            put("format", "hipuppy-export-decrypted-v1")
            put("exported_at", raw.exportedAt)
            put("account", buildJsonObject {
                put("account_id", raw.account.accountId)
                raw.account.username?.let { put("username", it) }
                put("created_at", raw.account.createdAt)
                put("profile", decryptedProfile)
            })
            put("sessions", buildJsonArray {
                raw.sessions.forEach { s ->
                    add(buildJsonObject {
                        put("id", s.id)
                        put("platform", s.platform)
                        put("current", s.current)
                        put("created_at", s.createdAt)
                        put("last_seen_at", s.lastSeenAt)
                    })
                }
            })
            put("blocked", buildJsonArray { raw.blocked.forEach { add(JsonPrimitive(it)) } })
            put("requests", decryptedRequests)
            put("contexts", decryptedContexts)
        }
        return prettyJson.encodeToString(doc)
    }
}
