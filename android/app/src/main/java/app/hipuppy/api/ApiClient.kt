package app.hipuppy.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.serializer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class TokenPair(
    val accessToken: String,
    val accessExpiresAt: String,
    val refreshToken: String,
    val refreshExpiresAt: String,
)

interface TokenProvider {
    suspend fun getTokens(): TokenPair?
    suspend fun saveTokens(tokens: TokenPair)
    suspend fun onSessionExpired()
}

class ApiClient(
    private val baseUrl: String,
    private val tokenProvider: TokenProvider,
    private val json: Json = HiPuppyJson,
    private val http: OkHttpClient = defaultOkHttpClient(),
) {
    private val refreshMutex = Mutex()
    private val normalizedBase = baseUrl.trimEnd('/')

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val OCTET_MEDIA = "application/octet-stream".toMediaType()

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    // Auth --------------------------------------------------------------------------------

    suspend fun pow(): PowOut =
        postJson("/auth/pow", JsonObject(emptyMap()), JsonObject.serializer(), PowOut.serializer(), auth = false)

    suspend fun passwordSignupStart(req: PasswordSignupStartRequest): PasswordSignupStartResponse =
        postJson("/auth/password/signup/start", req, PasswordSignupStartRequest.serializer(), PasswordSignupStartResponse.serializer(), auth = false)

    suspend fun passwordSignupFinish(req: PasswordSignupFinishRequest): SessionOut =
        postJson("/auth/password/signup/finish", req, PasswordSignupFinishRequest.serializer(), SessionOut.serializer(), auth = false)

    suspend fun passwordLoginStart(req: PasswordLoginStartRequest): PasswordLoginStartResponse =
        postJson("/auth/password/login/start", req, PasswordLoginStartRequest.serializer(), PasswordLoginStartResponse.serializer(), auth = false)

    suspend fun passwordLoginFinish(req: PasswordLoginFinishRequest): SessionOut =
        postJson("/auth/password/login/finish", req, PasswordLoginFinishRequest.serializer(), SessionOut.serializer(), auth = false)

    suspend fun passkeySignupStart(req: PasskeySignupStartRequest): PasskeyStartResponse =
        postJson("/auth/passkey/signup/start", req, PasskeySignupStartRequest.serializer(), PasskeyStartResponse.serializer(), auth = false)

    suspend fun passkeySignupFinish(req: PasskeySignupFinishRequest): SessionOut =
        postJson("/auth/passkey/signup/finish", req, PasskeySignupFinishRequest.serializer(), SessionOut.serializer(), auth = false)

    suspend fun passkeyLoginStart(req: PasskeyLoginStartRequest): PasskeyStartResponse =
        postJson("/auth/passkey/login/start", req, PasskeyLoginStartRequest.serializer(), PasskeyStartResponse.serializer(), auth = false)

    suspend fun passkeyLoginFinish(req: PasskeyLoginFinishRequest): SessionOut =
        postJson("/auth/passkey/login/finish", req, PasskeyLoginFinishRequest.serializer(), SessionOut.serializer(), auth = false)

    suspend fun oauthSignIn(req: OAuthSignInRequest): OAuthSignInResponse =
        postJson("/auth/oauth", req, OAuthSignInRequest.serializer(), OAuthSignInResponse.serializer(), auth = false)

    suspend fun oauthSignup(req: OAuthSignupRequest): SessionOut =
        postJson("/auth/oauth/signup", req, OAuthSignupRequest.serializer(), SessionOut.serializer(), auth = false)

    suspend fun recoveryStart(req: RecoveryStartRequest): RecoveryStartResponse =
        postJson("/auth/recovery/start", req, RecoveryStartRequest.serializer(), RecoveryStartResponse.serializer(), auth = false)

    suspend fun recoveryFinish(req: RecoveryFinishRequest): SessionOut =
        postJson("/auth/recovery/finish", req, RecoveryFinishRequest.serializer(), SessionOut.serializer(), auth = false)

    suspend fun refresh(refreshToken: String): TokensOut =
        postJson("/auth/refresh", RefreshRequest(refreshToken), RefreshRequest.serializer(), TokensOut.serializer(), auth = false)

    suspend fun logout(): OkResponse =
        postJson("/auth/logout", JsonObject(emptyMap()), JsonObject.serializer(), OkResponse.serializer(), auth = true)

    // Me ----------------------------------------------------------------------------------

    suspend fun getMe(): MeOut =
        getJson("/me", MeOut.serializer())

    suspend fun deleteMe(confirmUsername: String): OkResponse =
        deleteJson("/me", DeleteMeRequest(confirmUsername), DeleteMeRequest.serializer(), OkResponse.serializer())

    suspend fun setUsername(username: String): OkResponse =
        putJson("/me/username", SetUsernameRequest(username), SetUsernameRequest.serializer(), OkResponse.serializer())

    suspend fun setProfile(sealedProfile: String?): OkResponse =
        putJson("/me/profile", SetProfileRequest(sealedProfile), SetProfileRequest.serializer(), OkResponse.serializer())

    suspend fun getKeys(): KeyBundleDto =
        getJson("/me/keys", KeyBundleDto.serializer())

    suspend fun putWrap(wrapJson: String): OkResponse {
        val obj = json.parseToJsonElement(wrapJson) as JsonObject
        return putJson("/me/wraps", obj, JsonObject.serializer(), OkResponse.serializer())
    }

    suspend fun deleteWrap(unlocker: String, credential: String? = null): OkResponse =
        deleteJson("/me/wraps", DeleteWrapRequest(unlocker, credential), DeleteWrapRequest.serializer(), OkResponse.serializer())

    suspend fun rotateRecovery(recoveryPk: String, wrapJson: String): OkResponse {
        val obj = json.parseToJsonElement(wrapJson) as JsonObject
        return putJson(
            "/me/recovery",
            RotateRecoveryRequest(recoveryPk, obj),
            RotateRecoveryRequest.serializer(),
            OkResponse.serializer(),
        )
    }

    suspend fun changePasswordStart(registrationRequest: String): PasswordChangeStartResponse =
        postJson(
            "/me/password/start",
            PasswordChangeStartRequest(registrationRequest),
            PasswordChangeStartRequest.serializer(),
            PasswordChangeStartResponse.serializer(),
        )

    suspend fun changePasswordFinish(
        ceremony: String,
        registrationUpload: String,
        wrapJson: String,
        signOutOthers: Boolean,
    ): OkResponse {
        val wrapObj = json.parseToJsonElement(wrapJson) as JsonObject
        return postJson(
            "/me/password/finish",
            PasswordChangeFinishRequest(ceremony, registrationUpload, wrapObj, signOutOthers),
            PasswordChangeFinishRequest.serializer(),
            OkResponse.serializer(),
        )
    }

    suspend fun listPasskeys(): List<PasskeyOut> =
        getJson("/me/passkeys", ListSerializer(PasskeyOut.serializer()))

    suspend fun addPasskeyStart(): PasskeyStartResponse =
        postJson("/me/passkeys/start", JsonObject(emptyMap()), JsonObject.serializer(), PasskeyStartResponse.serializer())

    suspend fun addPasskeyFinish(ceremony: String, credential: JsonObject): PasskeyAddFinishResponse =
        postJson(
            "/me/passkeys/finish",
            PasskeyAddFinishRequest(ceremony, credential),
            PasskeyAddFinishRequest.serializer(),
            PasskeyAddFinishResponse.serializer(),
        )

    suspend fun deletePasskey(id: String): OkResponse =
        deleteEmpty("/me/passkeys/${encodePath(id)}", OkResponse.serializer())

    suspend fun linkOauth(req: OAuthLinkRequest): OkResponse =
        postJson("/me/oauth", req, OAuthLinkRequest.serializer(), OkResponse.serializer())

    suspend fun unlinkOauth(provider: String): OkResponse =
        deleteEmpty("/me/oauth/${encodePath(provider)}", OkResponse.serializer())

    suspend fun listSessions(): List<SessionInfoDto> =
        getJson("/me/sessions", ListSerializer(SessionInfoDto.serializer()))

    suspend fun endSession(id: String): OkResponse =
        deleteEmpty("/me/sessions/${encodePath(id)}", OkResponse.serializer())

    suspend fun listNotices(): List<NoticeOut> =
        getJson("/me/notices", ListSerializer(NoticeOut.serializer()))

    suspend fun dismissNotice(id: String): OkResponse =
        deleteEmpty("/me/notices/${encodePath(id)}", OkResponse.serializer())

    suspend fun listBlocks(): List<String> =
        getJson("/me/blocks", ListSerializer(String.serializer()))

    suspend fun blockUser(username: String): OkResponse =
        putJson("/me/blocks/${encodePath(username)}", JsonObject(emptyMap()), JsonObject.serializer(), OkResponse.serializer())

    suspend fun unblockUser(username: String): OkResponse =
        deleteEmpty("/me/blocks/${encodePath(username)}", OkResponse.serializer())

    suspend fun exportData(): RawExportResponse =
        getJson("/me/export", RawExportResponse.serializer())

    suspend fun lookupUser(username: String): PersonOut =
        getJson("/users/${encodePath(username)}", PersonOut.serializer())

    // Requests ----------------------------------------------------------------------------

    suspend fun listRequests(): List<RequestOut> =
        getJson("/requests", ListSerializer(RequestOut.serializer()))

    suspend fun createRequest(req: CreateRequestBody): RequestOut =
        postJson("/requests", req, CreateRequestBody.serializer(), RequestOut.serializer())

    suspend fun acceptRequest(id: String, req: AcceptRequestBody): ContextOut =
        postJson("/requests/${encodePath(id)}/accept", req, AcceptRequestBody.serializer(), ContextOut.serializer())

    suspend fun denyRequest(id: String): OkResponse =
        postJson("/requests/${encodePath(id)}/deny", JsonObject(emptyMap()), JsonObject.serializer(), OkResponse.serializer())

    suspend fun cancelRequest(id: String): OkResponse =
        postJson("/requests/${encodePath(id)}/cancel", JsonObject(emptyMap()), JsonObject.serializer(), OkResponse.serializer())

    // Contexts ----------------------------------------------------------------------------

    suspend fun listContexts(): List<ContextOut> =
        getJson("/contexts", ListSerializer(ContextOut.serializer()))

    suspend fun getContext(id: String): ContextOut =
        getJson("/contexts/${encodePath(id)}", ContextOut.serializer())

    suspend fun createSoloContext(req: CreateSoloRequest): ContextOut =
        postJson("/contexts/solo", req, CreateSoloRequest.serializer(), ContextOut.serializer())

    suspend fun leaveContext(id: String): OkResponse =
        deleteEmpty("/contexts/${encodePath(id)}", OkResponse.serializer())

    suspend fun setMeta(contextId: String, sealed: String, baseVersion: Int): VersionOut =
        putJson(
            "/contexts/${encodePath(contextId)}/meta",
            VersionedSealedRequest(sealed, baseVersion),
            VersionedSealedRequest.serializer(),
            VersionOut.serializer(),
        )

    suspend fun setTz(contextId: String, tz: String): OkResponse =
        putJson("/contexts/${encodePath(contextId)}/tz", SetTzRequest(tz), SetTzRequest.serializer(), OkResponse.serializer())

    suspend fun setLimits(contextId: String, sealed: String, baseVersion: Int): VersionOut =
        putJson(
            "/contexts/${encodePath(contextId)}/limits",
            VersionedSealedRequest(sealed, baseVersion),
            VersionedSealedRequest.serializer(),
            VersionOut.serializer(),
        )

    suspend fun ackLimits(contextId: String, version: Int): OkResponse =
        postJson(
            "/contexts/${encodePath(contextId)}/limits/ack",
            AckLimitsRequest(version),
            AckLimitsRequest.serializer(),
            OkResponse.serializer(),
        )

    suspend fun pauseContext(contextId: String): OkResponse =
        postJson("/contexts/${encodePath(contextId)}/pause", JsonObject(emptyMap()), JsonObject.serializer(), OkResponse.serializer())

    suspend fun resumeContext(contextId: String): OkResponse =
        postJson("/contexts/${encodePath(contextId)}/resume", JsonObject(emptyMap()), JsonObject.serializer(), OkResponse.serializer())

    suspend fun listCheckins(contextId: String, limit: Int? = null): List<CheckInOut> {
        val qs = buildQuery(mapOf("limit" to limit?.toString()))
        return getJson("/contexts/${encodePath(contextId)}/checkins$qs", ListSerializer(CheckInOut.serializer()))
    }

    suspend fun addCheckin(contextId: String, req: CheckInCreateRequest): OkResponse =
        postJson(
            "/contexts/${encodePath(contextId)}/checkins",
            req,
            CheckInCreateRequest.serializer(),
            OkResponse.serializer(),
        )

    // Actions, Completions, Rewards, Redemptions, Ledger ----------------------------------

    suspend fun listActions(contextId: String): List<ActionOut> =
        getJson("/contexts/${encodePath(contextId)}/actions", ListSerializer(ActionOut.serializer()))

    suspend fun createAction(contextId: String, req: CreateActionRequest): ActionOut =
        postJson("/contexts/${encodePath(contextId)}/actions", req, CreateActionRequest.serializer(), ActionOut.serializer())

    suspend fun updateAction(contextId: String, actionId: String, req: UpdateActionRequest): ActionOut =
        putJson(
            "/contexts/${encodePath(contextId)}/actions/${encodePath(actionId)}",
            req,
            UpdateActionRequest.serializer(),
            ActionOut.serializer(),
        )

    suspend fun deleteAction(contextId: String, actionId: String): OkResponse =
        deleteEmpty("/contexts/${encodePath(contextId)}/actions/${encodePath(actionId)}", OkResponse.serializer())

    suspend fun actionHistory(contextId: String, actionId: String): List<ActionCloseOut> =
        getJson(
            "/contexts/${encodePath(contextId)}/actions/${encodePath(actionId)}/history",
            ListSerializer(ActionCloseOut.serializer()),
        )

    suspend fun listCompletions(
        contextId: String,
        actionId: String? = null,
        before: String? = null,
        limit: Int? = null,
    ): List<CompletionOut> {
        val qs = buildQuery(mapOf("action" to actionId, "before" to before, "limit" to limit?.toString()))
        return getJson("/contexts/${encodePath(contextId)}/completions$qs", ListSerializer(CompletionOut.serializer()))
    }

    suspend fun createCompletion(contextId: String, req: CreateCompletionRequest): CreateCompletionResponse =
        postJson(
            "/contexts/${encodePath(contextId)}/completions",
            req,
            CreateCompletionRequest.serializer(),
            CreateCompletionResponse.serializer(),
        )

    suspend fun voidCompletion(contextId: String, completionId: String, sealedReason: String?): BalanceOut =
        postJson(
            "/contexts/${encodePath(contextId)}/completions/${encodePath(completionId)}/void",
            SealedReasonRequest(sealedReason),
            SealedReasonRequest.serializer(),
            BalanceOut.serializer(),
        )

    suspend fun listRewards(contextId: String): List<RewardOut> =
        getJson("/contexts/${encodePath(contextId)}/rewards", ListSerializer(RewardOut.serializer()))

    suspend fun createReward(contextId: String, req: CreateRewardRequest): RewardOut =
        postJson("/contexts/${encodePath(contextId)}/rewards", req, CreateRewardRequest.serializer(), RewardOut.serializer())

    suspend fun updateReward(
        contextId: String,
        rewardId: String,
        cost: Long? = null,
        maxClaimsPresent: Boolean = false,
        maxClaims: Int? = null,
        sealedBody: String? = null,
        active: Boolean? = null,
    ): RewardOut {
        val body = buildJsonObject {
            if (cost != null) put("cost", JsonPrimitive(cost))
            if (maxClaimsPresent) {
                put("max_claims", if (maxClaims == null) JsonNull else JsonPrimitive(maxClaims))
            }
            if (sealedBody != null) put("sealed_body", JsonPrimitive(sealedBody))
            if (active != null) put("active", JsonPrimitive(active))
        }
        return putJson(
            "/contexts/${encodePath(contextId)}/rewards/${encodePath(rewardId)}",
            body,
            JsonObject.serializer(),
            RewardOut.serializer(),
        )
    }

    suspend fun deleteReward(contextId: String, rewardId: String): OkResponse =
        deleteEmpty("/contexts/${encodePath(contextId)}/rewards/${encodePath(rewardId)}", OkResponse.serializer())

    suspend fun listRedemptions(
        contextId: String,
        before: String? = null,
        limit: Int? = null,
    ): List<RedemptionOut> {
        val qs = buildQuery(mapOf("before" to before, "limit" to limit?.toString()))
        return getJson("/contexts/${encodePath(contextId)}/redemptions$qs", ListSerializer(RedemptionOut.serializer()))
    }

    suspend fun createRedemption(contextId: String, req: CreateRedemptionRequest): CreateRedemptionResponse =
        postJson(
            "/contexts/${encodePath(contextId)}/redemptions",
            req,
            CreateRedemptionRequest.serializer(),
            CreateRedemptionResponse.serializer(),
        )

    suspend fun fulfillRedemption(contextId: String, redemptionId: String): OkResponse =
        postJson(
            "/contexts/${encodePath(contextId)}/redemptions/${encodePath(redemptionId)}/fulfill",
            JsonObject(emptyMap()),
            JsonObject.serializer(),
            OkResponse.serializer(),
        )

    suspend fun declineRedemption(contextId: String, redemptionId: String, sealedReason: String?): BalanceOut =
        postJson(
            "/contexts/${encodePath(contextId)}/redemptions/${encodePath(redemptionId)}/decline",
            SealedReasonRequest(sealedReason),
            SealedReasonRequest.serializer(),
            BalanceOut.serializer(),
        )

    suspend fun listLedger(
        contextId: String,
        before: String? = null,
        limit: Int? = null,
    ): List<LedgerOut> {
        val qs = buildQuery(mapOf("before" to before, "limit" to limit?.toString()))
        return getJson("/contexts/${encodePath(contextId)}/ledger$qs", ListSerializer(LedgerOut.serializer()))
    }

    suspend fun adjustLedger(contextId: String, req: AdjustLedgerRequest): BalanceOut =
        postJson("/contexts/${encodePath(contextId)}/ledger", req, AdjustLedgerRequest.serializer(), BalanceOut.serializer())

    // Blobs -------------------------------------------------------------------------------

    suspend fun getBlobTickets(count: Int = 1): BlobTicketsResponse =
        postJson("/blobs/tickets", BlobTicketsRequest(count.coerceIn(1, 10)), BlobTicketsRequest.serializer(), BlobTicketsResponse.serializer())

    /** Uploads raw sealed blob bytes. Does NOT send an Authorization header. */
    suspend fun uploadBlob(ticket: String, sealedBytes: ByteArray): BlobUploadResponse {
        val req = Request.Builder()
            .url("$normalizedBase/blobs")
            .header("x-blob-ticket", ticket)
            .put(sealedBytes.toRequestBody(OCTET_MEDIA))
            .build()
        val body = executeRaw(req, auth = false)
        return json.decodeFromString(BlobUploadResponse.serializer(), body.decodeToString())
    }

    /** Downloads raw sealed blob bytes. Does NOT send an Authorization header. */
    suspend fun downloadBlob(blobId: String): ByteArray {
        val req = Request.Builder()
            .url("$normalizedBase/blobs/${encodePath(blobId)}")
            .get()
            .build()
        return executeRaw(req, auth = false)
    }

    /** Deletes a blob using its delete token. Does NOT send an Authorization header. */
    suspend fun deleteBlob(blobId: String, deleteToken: String): OkResponse {
        val req = Request.Builder()
            .url("$normalizedBase/blobs/${encodePath(blobId)}")
            .header("x-delete-token", deleteToken)
            .delete()
            .build()
        val body = executeRaw(req, auth = false)
        return json.decodeFromString(OkResponse.serializer(), body.decodeToString())
    }

    // Safety ------------------------------------------------------------------------------

    suspend fun createReport(req: ReportRequest): OkResponse =
        postJson("/reports", req, ReportRequest.serializer(), OkResponse.serializer())

    suspend fun getModerationKey(): ModerationKeyResponse =
        getJson("/moderation-key", ModerationKeyResponse.serializer(), auth = false)

    // HTTP machinery ----------------------------------------------------------------------

    private suspend fun <Resp> getJson(
        path: String,
        respSerializer: KSerializer<Resp>,
        auth: Boolean = true,
    ): Resp {
        val req = Request.Builder().url("$normalizedBase$path").get().build()
        val bytes = executeRaw(req, auth)
        return json.decodeFromString(respSerializer, bytes.decodeToString())
    }

    private suspend fun <Req, Resp> postJson(
        path: String,
        body: Req,
        reqSerializer: KSerializer<Req>,
        respSerializer: KSerializer<Resp>,
        auth: Boolean = true,
    ): Resp {
        val payload = json.encodeToString(reqSerializer, body)
        val req = Request.Builder()
            .url("$normalizedBase$path")
            .post(payload.toRequestBody(JSON_MEDIA))
            .build()
        val bytes = executeRaw(req, auth)
        return json.decodeFromString(respSerializer, bytes.decodeToString())
    }

    private suspend fun <Req, Resp> putJson(
        path: String,
        body: Req,
        reqSerializer: KSerializer<Req>,
        respSerializer: KSerializer<Resp>,
        auth: Boolean = true,
    ): Resp {
        val payload = json.encodeToString(reqSerializer, body)
        val req = Request.Builder()
            .url("$normalizedBase$path")
            .put(payload.toRequestBody(JSON_MEDIA))
            .build()
        val bytes = executeRaw(req, auth)
        return json.decodeFromString(respSerializer, bytes.decodeToString())
    }

    private suspend fun <Req, Resp> deleteJson(
        path: String,
        body: Req,
        reqSerializer: KSerializer<Req>,
        respSerializer: KSerializer<Resp>,
        auth: Boolean = true,
    ): Resp {
        val payload = json.encodeToString(reqSerializer, body)
        val req = Request.Builder()
            .url("$normalizedBase$path")
            .delete(payload.toRequestBody(JSON_MEDIA))
            .build()
        val bytes = executeRaw(req, auth)
        return json.decodeFromString(respSerializer, bytes.decodeToString())
    }

    private suspend fun <Resp> deleteEmpty(
        path: String,
        respSerializer: KSerializer<Resp>,
        auth: Boolean = true,
    ): Resp {
        val req = Request.Builder().url("$normalizedBase$path").delete().build()
        val bytes = executeRaw(req, auth)
        return json.decodeFromString(respSerializer, bytes.decodeToString())
    }

    private suspend fun executeRaw(baseRequest: Request, auth: Boolean): ByteArray {
        val firstTokens = if (auth) tokenProvider.getTokens() else null
        val firstReq = attachAuth(baseRequest, firstTokens?.accessToken, auth)
        val (status, bytes) = perform(firstReq)
        if (status in 200..299) return bytes

        if (status == 401 && auth && firstTokens != null) {
            val refreshed = singleFlightRefresh(failedAccessToken = firstTokens.accessToken)
            if (refreshed != null) {
                val retryReq = attachAuth(baseRequest, refreshed.accessToken, auth = true)
                val (retryStatus, retryBytes) = perform(retryReq)
                if (retryStatus in 200..299) return retryBytes
                if (retryStatus == 401) {
                    tokenProvider.onSessionExpired()
                }
                throw parseError(retryStatus, retryBytes)
            } else {
                tokenProvider.onSessionExpired()
            }
        }
        throw parseError(status, bytes)
    }

    private suspend fun singleFlightRefresh(failedAccessToken: String): TokenPair? = refreshMutex.withLock {
        val current = tokenProvider.getTokens() ?: return null
        if (current.accessToken != failedAccessToken) {
            // Another coroutine already refreshed the token!
            return current
        }
        return try {
            val out = refresh(current.refreshToken)
            val updated = TokenPair(
                accessToken = out.accessToken,
                accessExpiresAt = out.accessExpiresAt,
                refreshToken = out.refreshToken,
                refreshExpiresAt = out.refreshExpiresAt,
            )
            tokenProvider.saveTokens(updated)
            updated
        } catch (_: Exception) {
            null
        }
    }

    private fun attachAuth(req: Request, accessToken: String?, auth: Boolean): Request {
        if (!auth || accessToken.isNullOrEmpty()) return req
        return req.newBuilder().header("Authorization", "Bearer $accessToken").build()
    }

    private suspend fun perform(request: Request): Pair<Int, ByteArray> = withContext(Dispatchers.IO) {
        try {
            http.newCall(request).execute().use { resp ->
                resp.code to (resp.body?.bytes() ?: ByteArray(0))
            }
        } catch (e: IOException) {
            throw e
        }
    }

    private fun parseError(status: Int, bytes: ByteArray): ApiException {
        val text = bytes.decodeToString()
        val parsed = runCatching { json.decodeFromString(ApiErrorBody.serializer(), text) }.getOrNull()
        val code = parsed?.error?.takeIf { it.isNotBlank() } ?: when (status) {
            401 -> "unauthorized"
            404 -> "not_found"
            413 -> "too_large"
            429 -> "rate_limited"
            in 500..599 -> "internal"
            else -> "generic"
        }
        return ApiException(code = code, status = status, serverMessage = parsed?.message ?: text)
    }

    private fun encodePath(segment: String): String =
        URLEncoder.encode(segment, Charsets.UTF_8.name()).replace("+", "%20")

    private fun buildQuery(params: Map<String, String?>): String {
        val nonNull = params.filterValues { !it.isNullOrBlank() }
        if (nonNull.isEmpty()) return ""
        val urlBuilder = "http://placeholder.invalid/".toHttpUrl().newBuilder()
        nonNull.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }
        val encoded = urlBuilder.build().encodedQuery ?: return ""
        return "?$encoded"
    }
}
