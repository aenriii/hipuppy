package app.hipuppy.data

import app.hipuppy.api.ActionBodyPayload
import app.hipuppy.api.ActionOut
import app.hipuppy.api.ActionRule
import app.hipuppy.api.AdjustLedgerRequest
import app.hipuppy.api.ApiClient
import app.hipuppy.api.ApiException
import app.hipuppy.api.BlobRef
import app.hipuppy.api.CheckInBodyPayload
import app.hipuppy.api.CheckInCreateRequest
import app.hipuppy.api.CheckInOut
import app.hipuppy.api.CompletionBodyPayload
import app.hipuppy.api.CompletionOut
import app.hipuppy.api.ContextMetaPayload
import app.hipuppy.api.ContextOut
import app.hipuppy.api.CreateActionRequest
import app.hipuppy.api.CreateCompletionRequest
import app.hipuppy.api.CreateCompletionResponse
import app.hipuppy.api.CreateRedemptionRequest
import app.hipuppy.api.CreateRedemptionResponse
import app.hipuppy.api.CreateRewardRequest
import app.hipuppy.api.HiPuppyJson
import app.hipuppy.api.LedgerNotePayload
import app.hipuppy.api.LedgerOut
import app.hipuppy.api.LimitsPayload
import app.hipuppy.api.Mood
import app.hipuppy.api.PublicIdentityDto
import app.hipuppy.api.ReasonBodyPayload
import app.hipuppy.api.RedemptionBodyPayload
import app.hipuppy.api.RedemptionOut
import app.hipuppy.api.ReportRequest
import app.hipuppy.api.RewardBodyPayload
import app.hipuppy.api.RewardOut
import app.hipuppy.api.UpdateActionRequest
import app.hipuppy.reminders.ReminderCoordinator
import app.hipuppy.reminders.ScheduledReminder
import app.hipuppy.session.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import uniffi.hipuppy_core.Context as CoreContext
import uniffi.hipuppy_core.blobMaxBytes
import uniffi.hipuppy_core.blobOpen
import uniffi.hipuppy_core.blobSeal
import uniffi.hipuppy_core.newId
import uniffi.hipuppy_core.safetyNumber
import uniffi.hipuppy_core.sealBox

data class DecryptedAction(
    val raw: ActionOut,
    val body: ActionBodyPayload,
)

data class DecryptedCompletion(
    val raw: CompletionOut,
    val body: CompletionBodyPayload?,
    val voidReason: String?,
)

data class DecryptedReward(
    val raw: RewardOut,
    val body: RewardBodyPayload,
)

data class DecryptedRedemption(
    val raw: RedemptionOut,
    val body: RedemptionBodyPayload?,
    val reason: String?,
)

data class DecryptedLedgerEntry(
    val raw: LedgerOut,
    val note: String?,
)

data class DecryptedCheckIn(
    val raw: CheckInOut,
    val body: CheckInBodyPayload,
)

data class ContextSnapshot(
    val context: ContextOut,
    val meta: ContextMetaPayload,
    val limits: LimitsPayload,
    val actions: List<DecryptedAction>,
    val completions: List<DecryptedCompletion>,
    val rewards: List<DecryptedReward>,
    val redemptions: List<DecryptedRedemption>,
    val ledger: List<DecryptedLedgerEntry>,
    val checkins: List<DecryptedCheckIn>,
)

class ContextRepository(
    private val api: ApiClient,
    private val sessionManager: SessionManager,
    private val reminders: ReminderCoordinator,
) {
    suspend fun loadContext(contextId: String): ContextSnapshot = coroutineScope {
        val ctxDeferred = async { api.getContext(contextId) }
        val actionsDeferred = async { api.listActions(contextId) }
        val completionsDeferred = async { api.listCompletions(contextId, limit = 100) }
        val rewardsDeferred = async { api.listRewards(contextId) }
        val redemptionsDeferred = async { api.listRedemptions(contextId, limit = 100) }
        val ledgerDeferred = async { api.listLedger(contextId, limit = 100) }
        val checkinsDeferred = async { api.listCheckins(contextId, limit = 50) }

        val ctx = ctxDeferred.await()
        val key = sessionManager.openContext(ctx)

        val meta = decryptMeta(key, ctx)
        val limits = decryptLimits(key, ctx)

        val actions = actionsDeferred.await().map { a ->
            val body = openPayload(key, "action", a.id, a.sealedBody, ActionBodyPayload.serializer())
                ?: ActionBodyPayload(v = 1, title = "?")
            DecryptedAction(a, body)
        }

        val completions = completionsDeferred.await().map { c ->
            val body = c.sealedBody?.let { openPayload(key, "completion", c.id, it, CompletionBodyPayload.serializer()) }
            val voidReason = c.sealedVoidReason?.let {
                openPayload(key, "void", c.id, it, ReasonBodyPayload.serializer())?.reason
            }
            DecryptedCompletion(c, body, voidReason)
        }

        val rewards = rewardsDeferred.await().map { r ->
            val body = openPayload(key, "reward", r.id, r.sealedBody, RewardBodyPayload.serializer())
                ?: RewardBodyPayload(v = 1, title = "?")
            DecryptedReward(r, body)
        }

        val redemptions = redemptionsDeferred.await().map { red ->
            val body = red.sealedBody?.let { openPayload(key, "redemption", red.id, it, RedemptionBodyPayload.serializer()) }
            val reason = red.sealedReason?.let {
                openPayload(key, "decline", red.id, it, ReasonBodyPayload.serializer())?.reason
            }
            DecryptedRedemption(red, body, reason)
        }

        val ledger = ledgerDeferred.await().map { entry ->
            val note = entry.sealedNote?.let { sealed ->
                if (entry.reason == "void" && entry.refId != null) {
                    openPayload(key, "void", entry.refId, sealed, ReasonBodyPayload.serializer())?.reason
                } else {
                    openPayload(key, "ledger_note", ctx.id, sealed, LedgerNotePayload.serializer())?.note
                        ?: openPayload(key, "ledger_note", entry.id, sealed, LedgerNotePayload.serializer())?.note
                }
            }
            DecryptedLedgerEntry(entry, note)
        }

        val checkins = checkinsDeferred.await().mapNotNull { ci ->
            val body = openPayload(key, "checkin", ci.id, ci.sealedBody, CheckInBodyPayload.serializer())
                ?: return@mapNotNull null
            DecryptedCheckIn(ci, body)
        }

        syncRemindersForActions(ctx, actions)

        ContextSnapshot(
            context = ctx,
            meta = meta,
            limits = limits,
            actions = actions,
            completions = completions,
            rewards = rewards,
            redemptions = redemptions,
            ledger = ledger,
            checkins = checkins,
        )
    }

    private suspend fun syncRemindersForActions(ctx: ContextOut, actions: List<DecryptedAction>) {
        if (ctx.isPaused || ctx.status != "active") {
            reminders.clearContextReminders(ctx.id)
            return
        }
        val list = actions
            .filter { it.raw.active }
            .flatMap { act ->
                act.body.reminders.map { hhmm ->
                    ScheduledReminder(
                        contextId = ctx.id,
                        actionId = act.raw.id,
                        title = act.body.title,
                        time = hhmm,
                    )
                }
            }
        reminders.syncContextReminders(ctx.id, list)
    }

    // Actions -----------------------------------------------------------------------------

    suspend fun createAction(
        context: ContextOut,
        rule: ActionRule,
        body: ActionBodyPayload,
    ): DecryptedAction {
        val key = sessionManager.openContext(context)
        val id = newId()
        val sealed = key.seal("action", id, HiPuppyJson.encodeToString(ActionBodyPayload.serializer(), body))
        val out = api.createAction(context.id, CreateActionRequest(id = id, rule = rule, sealedBody = sealed))
        return DecryptedAction(out, body)
    }

    suspend fun updateAction(
        context: ContextOut,
        actionId: String,
        rule: ActionRule?,
        body: ActionBodyPayload?,
        active: Boolean?,
    ): DecryptedAction {
        val key = sessionManager.openContext(context)
        val sealed = body?.let {
            key.seal("action", actionId, HiPuppyJson.encodeToString(ActionBodyPayload.serializer(), it))
        }
        val out = api.updateAction(
            context.id,
            actionId,
            UpdateActionRequest(rule = rule, sealedBody = sealed, active = active),
        )
        val resolvedBody = body ?: openPayload(key, "action", actionId, out.sealedBody, ActionBodyPayload.serializer())
            ?: ActionBodyPayload(v = 1, title = "?")
        return DecryptedAction(out, resolvedBody)
    }

    suspend fun deleteAction(contextId: String, actionId: String) {
        api.deleteAction(contextId, actionId)
    }

    // Completions & Proof Blobs -----------------------------------------------------------

    suspend fun claimAction(
        context: ContextOut,
        actionId: String,
        note: String?,
        photoJpegBytes: ByteArray?,
    ): CreateCompletionResponse {
        val key = sessionManager.openContext(context)
        val completionId = newId()
        val proofRefs = mutableListOf<BlobRef>()

        if (photoJpegBytes != null) {
            val maxBytes = blobMaxBytes().toLong()
            if (photoJpegBytes.size.toLong() > maxBytes) {
                throw PhotoTooLargeException()
            }
            val ticket = api.getBlobTickets(1).tickets.first()
            val sealedBlob = withContext(Dispatchers.Default) { blobSeal(photoJpegBytes) }
            val uploaded = api.uploadBlob(ticket, sealedBlob.sealed)
            sessionManager.putCachedBlob(uploaded.id, photoJpegBytes)
            proofRefs += BlobRef(
                id = uploaded.id,
                key = sealedBlob.key,
                deleteToken = uploaded.deleteToken,
                mime = "image/jpeg",
                len = photoJpegBytes.size.toLong(),
            )
        }

        val cleanNote = note?.trim()?.takeIf { it.isNotEmpty() }
        val sealedBody = if (cleanNote != null || proofRefs.isNotEmpty()) {
            val payload = CompletionBodyPayload(v = 1, note = cleanNote, proof = proofRefs)
            key.seal("completion", completionId, HiPuppyJson.encodeToString(CompletionBodyPayload.serializer(), payload))
        } else {
            null
        }

        return api.createCompletion(
            context.id,
            CreateCompletionRequest(
                id = completionId,
                actionId = actionId,
                sealedBody = sealedBody,
                hasProof = proofRefs.isNotEmpty(),
            ),
        )
    }

    suspend fun voidCompletion(context: ContextOut, completionId: String, reason: String?): Long {
        val key = sessionManager.openContext(context)
        val clean = reason?.trim()?.takeIf { it.isNotEmpty() }
        val sealed = clean?.let {
            key.seal(
                "void",
                completionId,
                HiPuppyJson.encodeToString(ReasonBodyPayload.serializer(), ReasonBodyPayload(v = 1, reason = it)),
            )
        }
        return api.voidCompletion(context.id, completionId, sealed).balance
    }

    /** Downloads and decrypts a proof image, caching decrypted bytes in memory only. */
    suspend fun loadBlobImage(ref: BlobRef): ByteArray {
        sessionManager.getCachedBlob(ref.id)?.let { return it }
        val sealed = api.downloadBlob(ref.id)
        val plain = withContext(Dispatchers.Default) { blobOpen(ref.key, sealed) }
        sessionManager.putCachedBlob(ref.id, plain)
        return plain
    }

    // Rewards & Redemptions ---------------------------------------------------------------

    suspend fun createReward(
        context: ContextOut,
        cost: Long,
        maxClaims: Int?,
        body: RewardBodyPayload,
    ): DecryptedReward {
        val key = sessionManager.openContext(context)
        val id = newId()
        val sealed = key.seal("reward", id, HiPuppyJson.encodeToString(RewardBodyPayload.serializer(), body))
        val out = api.createReward(
            context.id,
            CreateRewardRequest(id = id, cost = cost, maxClaims = maxClaims, sealedBody = sealed),
        )
        return DecryptedReward(out, body)
    }

    suspend fun updateReward(
        context: ContextOut,
        rewardId: String,
        cost: Long,
        maxClaims: Int?,
        body: RewardBodyPayload,
        active: Boolean,
    ): DecryptedReward {
        val key = sessionManager.openContext(context)
        val sealed = key.seal("reward", rewardId, HiPuppyJson.encodeToString(RewardBodyPayload.serializer(), body))
        val out = api.updateReward(
            contextId = context.id,
            rewardId = rewardId,
            cost = cost,
            maxClaimsPresent = true,
            maxClaims = maxClaims,
            sealedBody = sealed,
            active = active,
        )
        return DecryptedReward(out, body)
    }

    suspend fun deleteReward(contextId: String, rewardId: String) {
        api.deleteReward(contextId, rewardId)
    }

    suspend fun redeemReward(context: ContextOut, rewardId: String, note: String? = null): CreateRedemptionResponse {
        val key = sessionManager.openContext(context)
        val id = newId()
        val clean = note?.trim()?.takeIf { it.isNotEmpty() }
        val sealed = clean?.let {
            key.seal(
                "redemption",
                id,
                HiPuppyJson.encodeToString(RedemptionBodyPayload.serializer(), RedemptionBodyPayload(v = 1, note = it)),
            )
        }
        return api.createRedemption(
            context.id,
            CreateRedemptionRequest(id = id, rewardId = rewardId, sealedBody = sealed),
        )
    }

    suspend fun fulfillRedemption(contextId: String, redemptionId: String) {
        api.fulfillRedemption(contextId, redemptionId)
    }

    suspend fun declineRedemption(context: ContextOut, redemptionId: String, reason: String?): Long {
        val key = sessionManager.openContext(context)
        val clean = reason?.trim()?.takeIf { it.isNotEmpty() }
        val sealed = clean?.let {
            key.seal(
                "decline",
                redemptionId,
                HiPuppyJson.encodeToString(ReasonBodyPayload.serializer(), ReasonBodyPayload(v = 1, reason = it)),
            )
        }
        return api.declineRedemption(context.id, redemptionId, sealed).balance
    }

    // Manual points -----------------------------------------------------------------------

    suspend fun adjustPoints(context: ContextOut, delta: Long, note: String?): Long {
        val key = sessionManager.openContext(context)
        val clean = note?.trim()?.takeIf { it.isNotEmpty() }
        val sealed = clean?.let {
            key.seal(
                "ledger_note",
                context.id,
                HiPuppyJson.encodeToString(LedgerNotePayload.serializer(), LedgerNotePayload(v = 1, note = it)),
            )
        }
        return api.adjustLedger(
            context.id,
            AdjustLedgerRequest(delta = delta, sealedNote = sealed, idempotencyKey = newId()),
        ).balance
    }

    // Meta & Limits (optimistic concurrency with 409 stale reload & reapply) --------------

    suspend fun updateMeta(
        contextId: String,
        transform: (ContextMetaPayload) -> ContextMetaPayload,
    ): Pair<ContextMetaPayload, Int> {
        var ctx = api.getContext(contextId)
        val key = sessionManager.openContext(ctx)
        repeat(3) { attempt ->
            val current = decryptMeta(key, ctx)
            val updated = transform(current)
            val sealed = key.seal("meta", ctx.id, HiPuppyJson.encodeToString(ContextMetaPayload.serializer(), updated))
            try {
                val res = api.setMeta(ctx.id, sealed, ctx.metaVersion)
                return updated to res.version
            } catch (e: ApiException) {
                if (e.status == 409 && e.code == "stale" && attempt < 2) {
                    ctx = api.getContext(contextId)
                } else {
                    throw e
                }
            }
        }
        throw ApiException("stale", 409, "Could not save meta after retries")
    }

    suspend fun updateTimezone(contextId: String, tz: String) {
        api.setTz(contextId, tz)
    }

    suspend fun updateLimits(
        contextId: String,
        transform: (LimitsPayload) -> LimitsPayload,
    ): Pair<LimitsPayload, Int> {
        var ctx = api.getContext(contextId)
        val key = sessionManager.openContext(ctx)
        repeat(3) { attempt ->
            val current = decryptLimits(key, ctx)
            val updated = transform(current)
            val sealed = key.seal("limits", ctx.id, HiPuppyJson.encodeToString(LimitsPayload.serializer(), updated))
            try {
                val res = api.setLimits(ctx.id, sealed, ctx.limitsVersion)
                return updated to res.version
            } catch (e: ApiException) {
                if (e.status == 409 && e.code == "stale" && attempt < 2) {
                    ctx = api.getContext(contextId)
                } else {
                    throw e
                }
            }
        }
        throw ApiException("stale", 409, "Could not save limits after retries")
    }

    suspend fun ackLimits(contextId: String, version: Int) {
        try {
            api.ackLimits(contextId, version)
        } catch (e: ApiException) {
            if (e.status == 409 && e.code == "stale") {
                val refreshed = api.getContext(contextId)
                api.ackLimits(contextId, refreshed.limitsVersion)
            } else {
                throw e
            }
        }
    }

    // Check-ins, Pause/Resume, Safety Number, Report, Leave -------------------------------

    suspend fun addCheckIn(context: ContextOut, mood: Mood, note: String?) {
        val key = sessionManager.openContext(context)
        val id = newId()
        val payload = CheckInBodyPayload(v = 1, mood = mood, note = note?.trim()?.takeIf { it.isNotEmpty() })
        val sealed = key.seal("checkin", id, HiPuppyJson.encodeToString(CheckInBodyPayload.serializer(), payload))
        api.addCheckin(context.id, CheckInCreateRequest(id = id, sealedBody = sealed))
    }

    suspend fun pauseContext(contextId: String) {
        api.pauseContext(contextId)
        reminders.clearContextReminders(contextId)
    }

    suspend fun resumeContext(contextId: String) {
        api.resumeContext(contextId)
    }

    suspend fun leaveContext(contextId: String) {
        api.leaveContext(contextId)
        reminders.clearContextReminders(contextId)
        sessionManager.evictContext(contextId)
    }

    fun computeSafetyNumber(context: ContextOut): String? {
        val partner = context.partner ?: return null
        val vault = sessionManager.requireVault()
        val partnerJson = HiPuppyJson.encodeToString(PublicIdentityDto.serializer(), partner.publicIdentity)
        return runCatching { safetyNumber(vault.publicIdentity(), partnerJson) }.getOrNull()
    }

    suspend fun submitReport(
        snapshot: ContextSnapshot,
        category: String,
        includeRecentHistory: Boolean,
        extraNote: String?,
    ) {
        val username = snapshot.context.partner?.username
        val modKey = runCatching { api.getModerationKey().key }.getOrNull()
        val sealedEvidence = if (modKey != null && (includeRecentHistory || !extraNote.isNullOrBlank())) {
            val evidenceJson = buildJsonObject {
                put("category", category)
                if (!extraNote.isNullOrBlank()) put("note", extraNote.trim())
                if (includeRecentHistory) {
                    put("context_id", snapshot.context.id)
                    put("actions", buildJsonArray {
                        snapshot.actions.take(20).forEach { a ->
                            add(buildJsonObject {
                                put("title", a.body.title)
                                a.body.description?.let { put("description", it) }
                            })
                        }
                    })
                    put("recent_completions", buildJsonArray {
                        snapshot.completions.take(20).forEach { c ->
                            add(buildJsonObject {
                                put("created_at", c.raw.createdAt)
                                c.body?.note?.let { put("note", it) }
                                c.voidReason?.let { put("void_reason", it) }
                            })
                        }
                    })
                    put("recent_checkins", buildJsonArray {
                        snapshot.checkins.take(10).forEach { ci ->
                            add(buildJsonObject {
                                put("created_at", ci.raw.createdAt)
                                put("mood", ci.body.mood.name.lowercase())
                                ci.body.note?.let { put("note", it) }
                            })
                        }
                    })
                }
            }.toString()
            sealBox(modKey, "report", evidenceJson.toByteArray(Charsets.UTF_8))
        } else {
            null
        }
        api.createReport(
            ReportRequest(
                username = username,
                category = category,
                sealedEvidence = sealedEvidence,
            ),
        )
    }

    // Helpers -----------------------------------------------------------------------------

    private fun decryptMeta(key: CoreContext, ctx: ContextOut): ContextMetaPayload {
        val sealed = ctx.sealedMeta ?: return ContextMetaPayload()
        return openPayload(key, "meta", ctx.id, sealed, ContextMetaPayload.serializer()) ?: ContextMetaPayload()
    }

    private fun decryptLimits(key: CoreContext, ctx: ContextOut): LimitsPayload {
        val sealed = ctx.sealedLimits ?: return LimitsPayload()
        return openPayload(key, "limits", ctx.id, sealed, LimitsPayload.serializer()) ?: LimitsPayload()
    }

    private fun <T> openPayload(
        key: CoreContext,
        kind: String,
        entityId: String,
        sealed: String,
        serializer: kotlinx.serialization.KSerializer<T>,
    ): T? = runCatching {
        val pt = key.open(kind, entityId, sealed)
        HiPuppyJson.decodeFromString(serializer, pt)
    }.getOrNull()
}
