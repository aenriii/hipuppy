package app.hipuppy.data

import app.hipuppy.api.AcceptRequestBody
import app.hipuppy.api.ApiClient
import app.hipuppy.api.ContextMetaPayload
import app.hipuppy.api.ContextOut
import app.hipuppy.api.CreateRequestBody
import app.hipuppy.api.CreateSoloRequest
import app.hipuppy.api.HiPuppyJson
import app.hipuppy.api.NoticeOut
import app.hipuppy.api.PersonOut
import app.hipuppy.api.PublicIdentityDto
import app.hipuppy.api.RequestBodyPayload
import app.hipuppy.api.RequestOut
import app.hipuppy.api.SealedContextKeyDto
import app.hipuppy.session.SessionManager
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.encodeToString
import uniffi.hipuppy_core.CoreException
import uniffi.hipuppy_core.newId
import uniffi.hipuppy_core.sealBox
import uniffi.hipuppy_core.verifyIdentity
import java.time.ZoneId

data class HomeContextItem(
    val context: ContextOut,
    val meta: ContextMetaPayload,
)

data class DecryptedRequest(
    val raw: RequestOut,
    val message: String?,
)

data class HomeSnapshot(
    val contexts: List<HomeContextItem>,
    val incomingRequestCount: Int,
    val notices: List<NoticeOut>,
)

class HomeRepository(
    private val api: ApiClient,
    private val sessionManager: SessionManager,
) {
    suspend fun loadHome(): HomeSnapshot = coroutineScope {
        val contextsDeferred = async { api.listContexts() }
        val requestsDeferred = async { api.listRequests() }
        val noticesDeferred = async { api.listNotices() }

        val rawContexts = contextsDeferred.await()
        val requests = requestsDeferred.await()
        val notices = noticesDeferred.await()

        val items = rawContexts.map { ctx ->
            val meta = decryptMetaSafe(ctx)
            HomeContextItem(context = ctx, meta = meta)
        }
        HomeSnapshot(
            contexts = items,
            incomingRequestCount = requests.count { it.direction == "incoming" },
            notices = notices,
        )
    }

    private suspend fun decryptMetaSafe(ctx: ContextOut): ContextMetaPayload {
        val sealed = ctx.sealedMeta ?: return ContextMetaPayload()
        return runCatching {
            val open = sessionManager.openContext(ctx)
            val json = open.open("meta", ctx.id, sealed)
            HiPuppyJson.decodeFromString(ContextMetaPayload.serializer(), json)
        }.getOrDefault(ContextMetaPayload())
    }

    suspend fun loadRequests(): List<DecryptedRequest> {
        val vault = sessionManager.requireVault()
        return api.listRequests().map { req ->
            val msg = if (req.direction == "incoming" && !req.sealedBody.isNullOrBlank()) {
                runCatching {
                    val bytes = vault.openBox("request", req.sealedBody)
                    val payload = HiPuppyJson.decodeFromString(
                        RequestBodyPayload.serializer(),
                        bytes.decodeToString(),
                    )
                    payload.message
                }.getOrNull()
            } else {
                null
            }
            DecryptedRequest(raw = req, message = msg)
        }
    }

    suspend fun lookupUser(username: String): PersonOut {
        val clean = RuleValidator.normalizeUsername(username)
        val person = api.lookupUser(clean)
        val idJson = HiPuppyJson.encodeToString(PublicIdentityDto.serializer(), person.publicIdentity)
        if (!verifyIdentity(idJson)) {
            throw CoreException.Signature()
        }
        return person
    }

    suspend fun sendRequest(partner: PersonOut, role: String, message: String?): RequestOut {
        val trimmed = message?.trim()?.takeIf { it.isNotEmpty() }
        val sealed = if (trimmed != null) {
            val payloadJson = HiPuppyJson.encodeToString(
                RequestBodyPayload.serializer(),
                RequestBodyPayload(v = 1, message = trimmed),
            )
            sealBox(partner.publicIdentity.enc, "request", payloadJson.toByteArray(Charsets.UTF_8))
        } else {
            null
        }
        return api.createRequest(
            CreateRequestBody(
                toUsername = partner.username,
                role = role,
                sealedBody = sealed,
            ),
        )
    }

    suspend fun acceptRequest(
        request: RequestOut,
        tz: String = ZoneId.systemDefault().id,
    ): ContextOut {
        val vault = sessionManager.requireVault()
        val senderUsername = request.fromUsername
            ?: throw IllegalStateException("Requester has no username")
        val partner = lookupUser(senderUsername)
        val partnerIdentityJson = HiPuppyJson.encodeToString(
            PublicIdentityDto.serializer(),
            partner.publicIdentity,
        )
        val contextId = newId()
        val newCtx = vault.newContext(contextId, partnerIdentityJson)
        val forMe = HiPuppyJson.decodeFromString(SealedContextKeyDto.serializer(), newCtx.forMe)
        val forThemJson = newCtx.forThem ?: throw IllegalStateException("Missing partner sealed key")
        val forThem = HiPuppyJson.decodeFromString(SealedContextKeyDto.serializer(), forThemJson)
        val created = api.acceptRequest(
            request.id,
            AcceptRequestBody(
                contextId = contextId,
                tz = tz,
                keyForMe = forMe,
                keyForThem = forThem,
            ),
        )
        sessionManager.cacheOpenContext(contextId, newCtx.key)
        return created
    }

    suspend fun denyRequest(id: String) {
        api.denyRequest(id)
    }

    suspend fun cancelRequest(id: String) {
        api.cancelRequest(id)
    }

    suspend fun blockUser(username: String) {
        api.blockUser(RuleValidator.normalizeUsername(username))
    }

    suspend fun dismissNotice(id: String) {
        api.dismissNotice(id)
    }

    suspend fun createSolo(tz: String = ZoneId.systemDefault().id): ContextOut {
        val vault = sessionManager.requireVault()
        val contextId = newId()
        val newCtx = vault.newContext(contextId, null)
        val keyDto = HiPuppyJson.decodeFromString(SealedContextKeyDto.serializer(), newCtx.forMe)
        val created = api.createSoloContext(CreateSoloRequest(id = contextId, tz = tz, key = keyDto))
        sessionManager.cacheOpenContext(contextId, newCtx.key)
        return created
    }
}
