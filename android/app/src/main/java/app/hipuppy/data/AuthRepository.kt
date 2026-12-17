package app.hipuppy.data

import app.hipuppy.api.ApiClient
import app.hipuppy.api.HiPuppyJson
import app.hipuppy.api.KeyBundleDto
import app.hipuppy.api.OAuthSignInRequest
import app.hipuppy.api.OAuthSignInResponse
import app.hipuppy.api.OAuthSignupRequest
import app.hipuppy.api.PasskeyLoginFinishRequest
import app.hipuppy.api.PasskeyLoginStartRequest
import app.hipuppy.api.PasskeySignupFinishRequest
import app.hipuppy.api.PasskeySignupStartRequest
import app.hipuppy.api.PasswordLoginFinishRequest
import app.hipuppy.api.PasswordLoginStartRequest
import app.hipuppy.api.PasswordSignupFinishRequest
import app.hipuppy.api.PasswordSignupStartRequest
import app.hipuppy.api.RecoveryFinishRequest
import app.hipuppy.api.RecoveryStartRequest
import app.hipuppy.api.TotpSetupDto
import app.hipuppy.reminders.ReminderCoordinator
import app.hipuppy.session.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import uniffi.hipuppy_core.PasswordLogin
import uniffi.hipuppy_core.PasswordRegistration
import uniffi.hipuppy_core.RecoveryCode
import uniffi.hipuppy_core.UnlockerKind
import uniffi.hipuppy_core.Vault
import uniffi.hipuppy_core.prfSalt
import uniffi.hipuppy_core.solvePow
import java.util.Base64

data class PendingPasswordSignup(
    val registration: PasswordRegistration,
    val ceremony: String,
    val registrationResponse: String,
    val totp: TotpSetupDto,
)

data class PendingPasskeyCeremony(
    val ceremony: String,
    val publicKeyRequestJson: String,
)

data class ParsedPasskeyResult(
    val credentialJson: JsonObject,
    val credentialIdB64: String?,
    val prfFirst: ByteArray?,
)

class AuthRepository(
    private val api: ApiClient,
    private val sessionManager: SessionManager,
    private val reminders: ReminderCoordinator,
) {
    companion object {
        const val TERMS_VERSION = 1
        const val PLATFORM = "android"

        fun prfSaltB64(): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(prfSalt())

        /**
         * Extracts the inner `publicKey` JSON from webauthn-rs options and injects
         * `extensions.prf.eval.first = base64url(prfSalt())`.
         */
        fun buildCredentialManagerRequestJson(serverOptions: JsonObject): String {
            val pk = serverOptions["publicKey"]?.jsonObject ?: serverOptions
            val existingExt = pk["extensions"]?.jsonObject ?: JsonObject(emptyMap())
            val prfExt = buildJsonObject {
                put("eval", buildJsonObject {
                    put("first", JsonPrimitive(prfSaltB64()))
                })
            }
            val mergedExt = JsonObject(existingExt + ("prf" to prfExt))
            val mergedPk = JsonObject(pk + ("extensions" to mergedExt))
            return HiPuppyJson.encodeToString(JsonObject.serializer(), mergedPk)
        }

        /**
         * Parses the Credential Manager registration/authentication JSON response,
         * extracting the credential id and optional PRF output bytes.
         */
        fun parsePasskeyResponse(responseJson: String): ParsedPasskeyResult {
            val obj = HiPuppyJson.parseToJsonElement(responseJson).jsonObject
            val credId = obj["id"]?.jsonPrimitive?.content ?: obj["rawId"]?.jsonPrimitive?.content
            val prfFirstB64 = obj["clientExtensionResults"]?.jsonObject
                ?.get("prf")?.jsonObject
                ?.get("results")?.jsonObject
                ?.get("first")?.jsonPrimitive?.content
            val prfBytes = prfFirstB64?.let {
                runCatching { Base64.getUrlDecoder().decode(it) }.getOrNull()
            }
            return ParsedPasskeyResult(
                credentialJson = obj,
                credentialIdB64 = credId,
                prfFirst = prfBytes,
            )
        }
    }

    // Email + Password Signup -------------------------------------------------------------

    suspend fun startPasswordSignup(email: String, password: String): PendingPasswordSignup {
        val reg = withContext(Dispatchers.Default) { PasswordRegistration.start(password) }
        val start = api.passwordSignupStart(
            PasswordSignupStartRequest(
                email = email.trim(),
                registrationRequest = reg.request(),
            ),
        )
        return PendingPasswordSignup(
            registration = reg,
            ceremony = start.ceremony,
            registrationResponse = start.registrationResponse,
            totp = start.totp,
        )
    }

    suspend fun finishPasswordSignup(
        pending: PendingPasswordSignup,
        username: String,
        totpCode: String,
        recoveryCode: RecoveryCode,
    ) {
        val cleanUser = RuleValidator.normalizeUsername(username)
        val (uploadMsg, vault, bundleObj) = withContext(Dispatchers.Default) {
            val fin = pending.registration.finish(pending.registrationResponse)
            val v = Vault.create()
            val pwWrap = v.wrap(UnlockerKind.PASSWORD, fin.exportKey, null)
            val bundleStr = v.accountBundle(cleanUser, recoveryCode, listOf(pwWrap), TERMS_VERSION, PLATFORM)
            val obj = HiPuppyJson.parseToJsonElement(bundleStr).jsonObject
            Triple(fin.message, v, obj)
        }
        val session = api.passwordSignupFinish(
            PasswordSignupFinishRequest(
                ceremony = pending.ceremony,
                registrationUpload = uploadMsg,
                totpCode = totpCode.trim(),
                account = bundleObj,
            ),
        )
        sessionManager.onAuthenticatedUnlocked(session, vault, cleanUser)
    }

    // Passkey Signup ----------------------------------------------------------------------

    suspend fun startPasskeySignup(username: String): PendingPasskeyCeremony {
        val cleanUser = RuleValidator.normalizeUsername(username)
        val pow = api.pow()
        val nonce = withContext(Dispatchers.Default) {
            solvePow(pow.challenge)
        }
        val start = api.passkeySignupStart(
            PasskeySignupStartRequest(
                username = cleanUser,
                powChallenge = pow.challenge,
                powNonce = nonce.toLong(),
            ),
        )
        return PendingPasskeyCeremony(
            ceremony = start.ceremony,
            publicKeyRequestJson = buildCredentialManagerRequestJson(start.options),
        )
    }

    suspend fun finishPasskeySignup(
        ceremony: String,
        username: String,
        credentialResponseJson: String,
        recoveryCode: RecoveryCode,
    ) {
        val cleanUser = RuleValidator.normalizeUsername(username)
        val parsed = parsePasskeyResponse(credentialResponseJson)
        val (vault, bundleObj) = withContext(Dispatchers.Default) {
            val v = Vault.create()
            val bundleStr = v.accountBundle(cleanUser, recoveryCode, emptyList(), TERMS_VERSION, PLATFORM)
            v to HiPuppyJson.parseToJsonElement(bundleStr).jsonObject
        }
        val session = api.passkeySignupFinish(
            PasskeySignupFinishRequest(
                ceremony = ceremony,
                credential = parsed.credentialJson,
                account = bundleObj,
            ),
        )
        sessionManager.onAuthenticatedUnlocked(session, vault, cleanUser)

        // If the authenticator returned PRF output, store a passkey wrap for future sign-in unlock.
        if (parsed.prfFirst != null && parsed.credentialIdB64 != null) {
            val wrap = vault.wrap(UnlockerKind.PASSKEY, parsed.prfFirst, parsed.credentialIdB64)
            runCatching { api.putWrap(wrap.json) }
        }
    }

    // OAuth Sign-in & Signup (Google / Discord) -------------------------------------------

    suspend fun oauthSignInGoogle(idToken: String): OAuthSignInResponse {
        val resp = api.oauthSignIn(
            OAuthSignInRequest(provider = "google", idToken = idToken, platform = PLATFORM),
        )
        if (resp.status == "signed_in" && resp.session != null) {
            sessionManager.onAuthenticatedLocked(resp.session, username = null)
            runCatching { api.getMe().username }?.getOrNull()?.let { sessionManager.updateUsername(it) }
        }
        return resp
    }

    suspend fun oauthSignInDiscord(code: String, codeVerifier: String, redirectUri: String): OAuthSignInResponse {
        val resp = api.oauthSignIn(
            OAuthSignInRequest(
                provider = "discord",
                code = code,
                codeVerifier = codeVerifier,
                redirectUri = redirectUri,
                platform = PLATFORM,
            ),
        )
        if (resp.status == "signed_in" && resp.session != null) {
            sessionManager.onAuthenticatedLocked(resp.session, username = null)
            runCatching { api.getMe().username }?.getOrNull()?.let { sessionManager.updateUsername(it) }
        }
        return resp
    }

    suspend fun finishOAuthSignup(ceremony: String, username: String, recoveryCode: RecoveryCode) {
        val cleanUser = RuleValidator.normalizeUsername(username)
        val (vault, bundleObj) = withContext(Dispatchers.Default) {
            val v = Vault.create()
            val bundleStr = v.accountBundle(cleanUser, recoveryCode, emptyList(), TERMS_VERSION, PLATFORM)
            v to HiPuppyJson.parseToJsonElement(bundleStr).jsonObject
        }
        val session = api.oauthSignup(OAuthSignupRequest(ceremony = ceremony, account = bundleObj))
        sessionManager.onAuthenticatedUnlocked(session, vault, cleanUser)
    }

    // Password Sign-in --------------------------------------------------------------------

    suspend fun loginWithPassword(email: String, password: String, totpCode: String) {
        val login = withContext(Dispatchers.Default) { PasswordLogin.start(password) }
        val start = api.passwordLoginStart(
            PasswordLoginStartRequest(
                email = email.trim(),
                credentialRequest = login.request(),
            ),
        )
        val fin = withContext(Dispatchers.Default) {
            login.finish(start.credentialResponse)
        }
        val session = api.passwordLoginFinish(
            PasswordLoginFinishRequest(
                ceremony = start.ceremony,
                credentialFinalization = fin.message,
                totpCode = totpCode.trim(),
                platform = PLATFORM,
            ),
        )
        val keysJson = HiPuppyJson.encodeToString(KeyBundleDto.serializer(), session.keys)
        val vault = withContext(Dispatchers.Default) {
            Vault.unlock(keysJson, UnlockerKind.PASSWORD, fin.exportKey, null)
        }
        sessionManager.onAuthenticatedUnlocked(session, vault, username = null)
        runCatching { api.getMe().username }.getOrNull()?.let { sessionManager.updateUsername(it) }
    }

    // Passkey Sign-in ---------------------------------------------------------------------

    suspend fun startPasskeyLogin(username: String): PendingPasskeyCeremony {
        val cleanUser = RuleValidator.normalizeUsername(username)
        val start = api.passkeyLoginStart(PasskeyLoginStartRequest(cleanUser))
        return PendingPasskeyCeremony(
            ceremony = start.ceremony,
            publicKeyRequestJson = buildCredentialManagerRequestJson(start.options),
        )
    }

    suspend fun finishPasskeyLogin(
        ceremony: String,
        username: String,
        credentialResponseJson: String,
    ) {
        val cleanUser = RuleValidator.normalizeUsername(username)
        val parsed = parsePasskeyResponse(credentialResponseJson)
        val session = api.passkeyLoginFinish(
            PasskeyLoginFinishRequest(
                ceremony = ceremony,
                credential = parsed.credentialJson,
                platform = PLATFORM,
            ),
        )
        val prf = parsed.prfFirst
        val credId = parsed.credentialIdB64
        val hasMatchingWrap = prf != null &&
            credId != null &&
            session.keys.wraps.any { it.unlocker == "passkey" && it.credential == credId }

        if (hasMatchingWrap && prf != null && credId != null) {
            val keysJson = HiPuppyJson.encodeToString(KeyBundleDto.serializer(), session.keys)
            val unlocked = withContext(Dispatchers.Default) {
                runCatching {
                    Vault.unlock(keysJson, UnlockerKind.PASSKEY, prf, credId)
                }.getOrNull()
            }
            if (unlocked != null) {
                sessionManager.onAuthenticatedUnlocked(session, unlocked, cleanUser)
                return
            }
        }
        // Signed in without PRF wrap -> go to Unlock screen
        sessionManager.onAuthenticatedLocked(session, cleanUser)
    }

    // Recovery Sign-in --------------------------------------------------------------------

    suspend fun loginWithRecovery(username: String, recoveryCodeText: String) {
        val cleanUser = RuleValidator.normalizeUsername(username)
        val rc = withContext(Dispatchers.Default) { RecoveryCode.parse(recoveryCodeText) }
        val start = api.recoveryStart(RecoveryStartRequest(cleanUser))
        val sig = withContext(Dispatchers.Default) { rc.signChallenge(start.challenge) }
        val session = api.recoveryFinish(
            RecoveryFinishRequest(ceremony = start.ceremony, signature = sig, platform = PLATFORM),
        )
        val keysJson = HiPuppyJson.encodeToString(KeyBundleDto.serializer(), session.keys)
        val vault = withContext(Dispatchers.Default) {
            Vault.unlockWithRecovery(keysJson, rc)
        }
        sessionManager.onAuthenticatedUnlocked(session, vault, cleanUser, postRecoveryPrompt = true)
    }

    // Unlock existing session (signed in, no keys on device) ------------------------------

    suspend fun unlockWithRecovery(recoveryCodeText: String) {
        val rc = withContext(Dispatchers.Default) { RecoveryCode.parse(recoveryCodeText) }
        val keys = api.getKeys()
        val keysJson = HiPuppyJson.encodeToString(KeyBundleDto.serializer(), keys)
        val vault = withContext(Dispatchers.Default) {
            Vault.unlockWithRecovery(keysJson, rc)
        }
        sessionManager.unlockExistingSession(
            unlockedVault = vault,
            sealedIdentity = keys.sealedIdentity,
            publicIdentityJson = HiPuppyJson.encodeToString(app.hipuppy.api.PublicIdentityDto.serializer(), keys.publicIdentity),
        )
    }

    suspend fun unlockWithPasskeyResponse(credentialResponseJson: String) {
        val parsed = parsePasskeyResponse(credentialResponseJson)
        val prf = parsed.prfFirst ?: throw uniffi.hipuppy_core.CoreException.Unlock()
        val credId = parsed.credentialIdB64 ?: throw uniffi.hipuppy_core.CoreException.Unlock()
        val keys = api.getKeys()
        val keysJson = HiPuppyJson.encodeToString(KeyBundleDto.serializer(), keys)
        val vault = withContext(Dispatchers.Default) {
            Vault.unlock(keysJson, UnlockerKind.PASSKEY, prf, credId)
        }
        sessionManager.unlockExistingSession(
            unlockedVault = vault,
            sealedIdentity = keys.sealedIdentity,
            publicIdentityJson = HiPuppyJson.encodeToString(app.hipuppy.api.PublicIdentityDto.serializer(), keys.publicIdentity),
        )
    }

    suspend fun signOut() {
        runCatching { api.logout() }
        runCatching { reminders.clearAll() }
        sessionManager.clearSession()
    }
}
