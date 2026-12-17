package app.hipuppy.secure

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.hipuppy.api.HiPuppyJson
import app.hipuppy.api.TokenPair
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.secureDataStore: DataStore<Preferences> by preferencesDataStore(name = "hipuppy_secure_vault")

@Serializable
data class StoredTokens(
    val accessToken: String,
    val accessExpiresAt: String,
    val refreshToken: String,
    val refreshExpiresAt: String,
) {
    fun toTokenPair() = TokenPair(accessToken, accessExpiresAt, refreshToken, refreshExpiresAt)

    companion object {
        fun from(pair: TokenPair) = StoredTokens(
            accessToken = pair.accessToken,
            accessExpiresAt = pair.accessExpiresAt,
            refreshToken = pair.refreshToken,
            refreshExpiresAt = pair.refreshExpiresAt,
        )
    }
}

@Serializable
data class StoredSessionMeta(
    val accountId: String,
    val sessionId: String,
    val username: String? = null,
    val sealedIdentity: String,
    val publicIdentityJson: String,
)

interface CredentialStore {
    suspend fun saveTokens(tokens: TokenPair)
    suspend fun getTokens(): TokenPair?
    suspend fun saveSessionMeta(meta: StoredSessionMeta)
    suspend fun getSessionMeta(): StoredSessionMeta?
    suspend fun saveRootKey(rootKey: ByteArray)
    suspend fun getRootKey(): ByteArray?
    suspend fun saveContextKey(contextId: String, keyBytes: ByteArray)
    suspend fun getContextKey(contextId: String): ByteArray?
    suspend fun removeContextKey(contextId: String)
    suspend fun wipe()
}

/**
 * Encrypts all account secrets (root key, cached context keys, tokens, session metadata)
 * with a non-exportable Android Keystore AES-256-GCM key before persisting to DataStore.
 */
class AndroidSecureStore(
    private val context: Context,
) : CredentialStore {

    private val mutex = Mutex()

    private companion object {
        const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        const val KEY_ALIAS = "hipuppy_vault_aes_gcm_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
        const val IV_BYTES = 12

        val KEY_TOKENS = stringPreferencesKey("enc_tokens")
        val KEY_META = stringPreferencesKey("enc_meta")
        val KEY_ROOT = stringPreferencesKey("enc_root_key")
        fun contextKeyPref(id: String) = stringPreferencesKey("enc_ctx_$id")
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    private fun encrypt(plaintext: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plaintext)
        val combined = ByteArray(iv.size + ct.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ct, 0, combined, iv.size, ct.size)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(combined)
    }

    private fun decrypt(encoded: String): ByteArray? = runCatching {
        val combined = Base64.getUrlDecoder().decode(encoded)
        if (combined.size <= IV_BYTES) return null
        val iv = combined.copyOfRange(0, IV_BYTES)
        val ct = combined.copyOfRange(IV_BYTES, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.doFinal(ct)
    }.getOrNull()

    override suspend fun saveTokens(tokens: TokenPair) {
        mutex.withLock {
            val json = HiPuppyJson.encodeToString(StoredTokens.from(tokens))
            val enc = encrypt(json.toByteArray(Charsets.UTF_8))
            context.secureDataStore.edit { it[KEY_TOKENS] = enc }
        }
    }

    override suspend fun getTokens(): TokenPair? = mutex.withLock {
        val enc = context.secureDataStore.data.first()[KEY_TOKENS] ?: return null
        val pt = decrypt(enc) ?: return null
        runCatching {
            HiPuppyJson.decodeFromString<StoredTokens>(pt.toString(Charsets.UTF_8)).toTokenPair()
        }.getOrNull()
    }

    override suspend fun saveSessionMeta(meta: StoredSessionMeta) {
        mutex.withLock {
            val json = HiPuppyJson.encodeToString(meta)
            val enc = encrypt(json.toByteArray(Charsets.UTF_8))
            context.secureDataStore.edit { it[KEY_META] = enc }
        }
    }

    override suspend fun getSessionMeta(): StoredSessionMeta? = mutex.withLock {
        val enc = context.secureDataStore.data.first()[KEY_META] ?: return null
        val pt = decrypt(enc) ?: return null
        runCatching {
            HiPuppyJson.decodeFromString<StoredSessionMeta>(pt.toString(Charsets.UTF_8))
        }.getOrNull()
    }

    override suspend fun saveRootKey(rootKey: ByteArray) {
        mutex.withLock {
            val enc = encrypt(rootKey)
            context.secureDataStore.edit { it[KEY_ROOT] = enc }
        }
    }

    override suspend fun getRootKey(): ByteArray? = mutex.withLock {
        val enc = context.secureDataStore.data.first()[KEY_ROOT] ?: return null
        decrypt(enc)
    }

    override suspend fun saveContextKey(contextId: String, keyBytes: ByteArray) {
        mutex.withLock {
            val enc = encrypt(keyBytes)
            context.secureDataStore.edit { it[contextKeyPref(contextId)] = enc }
        }
    }

    override suspend fun getContextKey(contextId: String): ByteArray? = mutex.withLock {
        val enc = context.secureDataStore.data.first()[contextKeyPref(contextId)] ?: return null
        decrypt(enc)
    }

    override suspend fun removeContextKey(contextId: String) {
        mutex.withLock {
            context.secureDataStore.edit { it.remove(contextKeyPref(contextId)) }
        }
    }

    override suspend fun wipe() {
        mutex.withLock {
            context.secureDataStore.edit { it.clear() }
        }
    }
}

/**
 * Pure JVM in-memory implementation used by unit and live-server integration tests.
 */
class InMemoryCredentialStore : CredentialStore {
    private val mutex = Mutex()
    private var tokens: TokenPair? = null
    private var meta: StoredSessionMeta? = null
    private var rootKey: ByteArray? = null
    private val contextKeys = mutableMapOf<String, ByteArray>()

    override suspend fun saveTokens(tokens: TokenPair) = mutex.withLock { this.tokens = tokens }
    override suspend fun getTokens(): TokenPair? = mutex.withLock { tokens }
    override suspend fun saveSessionMeta(meta: StoredSessionMeta) = mutex.withLock { this.meta = meta }
    override suspend fun getSessionMeta(): StoredSessionMeta? = mutex.withLock { meta }
    override suspend fun saveRootKey(rootKey: ByteArray) = mutex.withLock { this.rootKey = rootKey.copyOf() }
    override suspend fun getRootKey(): ByteArray? = mutex.withLock { rootKey?.copyOf() }
    override suspend fun saveContextKey(contextId: String, keyBytes: ByteArray) = mutex.withLock {
        contextKeys[contextId] = keyBytes.copyOf()
    }

    override suspend fun getContextKey(contextId: String): ByteArray? = mutex.withLock {
        contextKeys[contextId]?.copyOf()
    }

    override suspend fun removeContextKey(contextId: String) = mutex.withLock {
        contextKeys.remove(contextId)
        Unit
    }

    override suspend fun wipe() = mutex.withLock {
        tokens = null
        meta = null
        rootKey?.fill(0)
        rootKey = null
        contextKeys.values.forEach { it.fill(0) }
        contextKeys.clear()
    }
}
