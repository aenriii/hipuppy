package app.hipuppy.session

import app.hipuppy.api.ContextOut
import app.hipuppy.api.HiPuppyJson
import app.hipuppy.api.PublicIdentityDto
import app.hipuppy.api.SealedContextKeyDto
import app.hipuppy.api.SessionOut
import app.hipuppy.api.TokenPair
import app.hipuppy.api.TokenProvider
import app.hipuppy.secure.CredentialStore
import app.hipuppy.secure.StoredSessionMeta
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import uniffi.hipuppy_core.Context as CoreContext
import uniffi.hipuppy_core.Vault

sealed interface SessionState {
    data object Loading : SessionState
    data object SignedOut : SessionState
    data class Locked(
        val accountId: String,
        val username: String?,
        val sealedIdentity: String,
        val publicIdentityJson: String,
    ) : SessionState

    data class Unlocked(
        val accountId: String,
        val username: String?,
        val publicIdentityJson: String,
        val postRecoveryPrompt: Boolean = false,
    ) : SessionState
}

/**
 * Holds the unlocked [Vault], open [CoreContext] keys, and memory-only decrypted image cache.
 * Restores keys from [CredentialStore] on launch via [Vault.fromRootKey].
 */
class SessionManager(
    private val store: CredentialStore,
    private val onSignedOutCallback: (() -> Unit)? = null,
) : TokenProvider {

    private val mutex = Mutex()
    private val _state = MutableStateFlow<SessionState>(SessionState.Loading)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    @Volatile
    private var vault: Vault? = null
    private val openContexts = mutableMapOf<String, CoreContext>()

    // Memory-only LRU cache of decrypted blob images (never persisted to disk).
    private val blobCacheLock = Any()
    private val blobCache = object : LinkedHashMap<String, ByteArray>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean =
            size > 40
    }

    suspend fun restore() = mutex.withLock {
        val tokens = store.getTokens()
        val meta = store.getSessionMeta()
        if (tokens == null || meta == null) {
            _state.value = SessionState.SignedOut
            return@withLock
        }
        val rootKey = store.getRootKey()
        if (rootKey != null) {
            val restored = runCatching {
                Vault.fromRootKey(rootKey, meta.sealedIdentity)
            }.getOrNull()
            if (restored != null) {
                vault?.close()
                vault = restored
                _state.value = SessionState.Unlocked(
                    accountId = meta.accountId,
                    username = meta.username,
                    publicIdentityJson = meta.publicIdentityJson,
                )
                return@withLock
            }
        }
        _state.value = SessionState.Locked(
            accountId = meta.accountId,
            username = meta.username,
            sealedIdentity = meta.sealedIdentity,
            publicIdentityJson = meta.publicIdentityJson,
        )
    }

    suspend fun onAuthenticatedUnlocked(
        session: SessionOut,
        unlockedVault: Vault,
        username: String?,
        postRecoveryPrompt: Boolean = false,
    ) = mutex.withLock {
        val publicIdJson = HiPuppyJson.encodeToString(PublicIdentityDto.serializer(), session.keys.publicIdentity)
        val tokens = TokenPair(
            accessToken = session.accessToken,
            accessExpiresAt = session.accessExpiresAt,
            refreshToken = session.refreshToken,
            refreshExpiresAt = session.refreshExpiresAt,
        )
        val meta = StoredSessionMeta(
            accountId = session.keys.accountId,
            sessionId = session.sessionId,
            username = username,
            sealedIdentity = session.keys.sealedIdentity,
            publicIdentityJson = publicIdJson,
        )
        store.saveTokens(tokens)
        store.saveSessionMeta(meta)
        store.saveRootKey(unlockedVault.rootKey())
        vault?.close()
        vault = unlockedVault
        _state.value = SessionState.Unlocked(
            accountId = meta.accountId,
            username = username,
            publicIdentityJson = publicIdJson,
            postRecoveryPrompt = postRecoveryPrompt,
        )
    }

    suspend fun onAuthenticatedLocked(
        session: SessionOut,
        username: String?,
    ) = mutex.withLock {
        val publicIdJson = HiPuppyJson.encodeToString(PublicIdentityDto.serializer(), session.keys.publicIdentity)
        val tokens = TokenPair(
            accessToken = session.accessToken,
            accessExpiresAt = session.accessExpiresAt,
            refreshToken = session.refreshToken,
            refreshExpiresAt = session.refreshExpiresAt,
        )
        val meta = StoredSessionMeta(
            accountId = session.keys.accountId,
            sessionId = session.sessionId,
            username = username,
            sealedIdentity = session.keys.sealedIdentity,
            publicIdentityJson = publicIdJson,
        )
        store.saveTokens(tokens)
        store.saveSessionMeta(meta)
        vault?.close()
        vault = null
        _state.value = SessionState.Locked(
            accountId = meta.accountId,
            username = username,
            sealedIdentity = meta.sealedIdentity,
            publicIdentityJson = publicIdJson,
        )
    }

    suspend fun unlockExistingSession(
        unlockedVault: Vault,
        sealedIdentity: String? = null,
        publicIdentityJson: String? = null,
        postRecoveryPrompt: Boolean = false,
    ) = mutex.withLock {
        val existingMeta = store.getSessionMeta()
            ?: error("Cannot unlock: no active session metadata")
        val updatedMeta = existingMeta.copy(
            sealedIdentity = sealedIdentity ?: existingMeta.sealedIdentity,
            publicIdentityJson = publicIdentityJson ?: existingMeta.publicIdentityJson,
        )
        store.saveSessionMeta(updatedMeta)
        store.saveRootKey(unlockedVault.rootKey())
        vault?.close()
        vault = unlockedVault
        _state.value = SessionState.Unlocked(
            accountId = updatedMeta.accountId,
            username = updatedMeta.username,
            publicIdentityJson = updatedMeta.publicIdentityJson,
            postRecoveryPrompt = postRecoveryPrompt,
        )
    }

    suspend fun updateUsername(username: String?) = mutex.withLock {
        val existingMeta = store.getSessionMeta() ?: return@withLock
        store.saveSessionMeta(existingMeta.copy(username = username))
        val cur = _state.value
        when (cur) {
            is SessionState.Unlocked -> _state.value = cur.copy(username = username)
            is SessionState.Locked -> _state.value = cur.copy(username = username)
            else -> Unit
        }
    }

    fun dismissPostRecoveryPrompt() {
        val cur = _state.value
        if (cur is SessionState.Unlocked && cur.postRecoveryPrompt) {
            _state.value = cur.copy(postRecoveryPrompt = false)
        }
    }

    fun requireVault(): Vault = vault ?: throw IllegalStateException("Vault is locked")

    fun currentAccountId(): String? = when (val s = _state.value) {
        is SessionState.Unlocked -> s.accountId
        is SessionState.Locked -> s.accountId
        else -> null
    }

    fun currentUsername(): String? = when (val s = _state.value) {
        is SessionState.Unlocked -> s.username
        is SessionState.Locked -> s.username
        else -> null
    }

    suspend fun openContext(ctx: ContextOut): CoreContext = mutex.withLock {
        openContexts[ctx.id]?.let { return@withLock it }

        // Try cached context key in keystore first
        val cachedBytes = store.getContextKey(ctx.id)
        if (cachedBytes != null) {
            val restored = runCatching { CoreContext.fromBytes(ctx.id, cachedBytes) }.getOrNull()
            if (restored != null) {
                openContexts[ctx.id] = restored
                return@withLock restored
            }
        }

        val v = vault ?: throw IllegalStateException("Vault is locked")
        val sealedKey = ctx.sealedKey ?: throw IllegalStateException("Missing sealed_key for context ${ctx.id}")
        val sealedKeyJson = HiPuppyJson.encodeToString(SealedContextKeyDto.serializer(), sealedKey)

        val myAccountId = currentAccountId()
        val sealerIdentityJson = if (ctx.keySealerId == myAccountId) {
            v.publicIdentity()
        } else {
            val partnerId = ctx.partner?.publicIdentity
                ?: throw IllegalStateException("Missing partner identity for sealer ${ctx.keySealerId}")
            HiPuppyJson.encodeToString(PublicIdentityDto.serializer(), partnerId)
        }

        val opened = v.openContext(ctx.id, sealedKeyJson, sealerIdentityJson)
        store.saveContextKey(ctx.id, opened.keyBytes())
        openContexts[ctx.id] = opened
        opened
    }

    suspend fun cacheOpenContext(contextId: String, coreContext: CoreContext) = mutex.withLock {
        openContexts[contextId] = coreContext
        store.saveContextKey(contextId, coreContext.keyBytes())
    }

    suspend fun evictContext(contextId: String) = mutex.withLock {
        openContexts.remove(contextId)?.close()
        store.removeContextKey(contextId)
    }

    fun getCachedBlob(blobId: String): ByteArray? = synchronized(blobCacheLock) {
        blobCache[blobId]
    }

    fun putCachedBlob(blobId: String, plaintext: ByteArray) = synchronized(blobCacheLock) {
        blobCache[blobId] = plaintext
    }

    suspend fun clearSession() = mutex.withLock {
        openContexts.values.forEach { runCatching { it.close() } }
        openContexts.clear()
        runCatching { vault?.close() }
        vault = null
        synchronized(blobCacheLock) { blobCache.clear() }
        store.wipe()
        _state.value = SessionState.SignedOut
        onSignedOutCallback?.invoke()
    }

    // TokenProvider -----------------------------------------------------------------------

    override suspend fun getTokens(): TokenPair? = store.getTokens()

    override suspend fun saveTokens(tokens: TokenPair) {
        store.saveTokens(tokens)
    }

    override suspend fun onSessionExpired() {
        clearSession()
    }
}
