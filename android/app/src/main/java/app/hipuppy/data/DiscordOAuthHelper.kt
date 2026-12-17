package app.hipuppy.data

import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

data class DiscordCallbackResult(
    val code: String,
    val codeVerifier: String,
    val redirectUri: String,
)

/**
 * Handles Discord OAuth2 Authorization Code + PKCE via Chrome Custom Tabs and
 * receives the `app.hipuppy://oauth/discord` redirect intent from MainActivity.
 */
class DiscordOAuthManager {
    companion object {
        const val REDIRECT_URI = "app.hipuppy://oauth/discord"
        private const val AUTH_URL = "https://discord.com/oauth2/authorize"
    }

    @Volatile
    private var pendingVerifier: String? = null
    @Volatile
    private var pendingState: String? = null

    private val _callbacks = MutableSharedFlow<DiscordCallbackResult>(extraBufferCapacity = 1)
    val callbacks: SharedFlow<DiscordCallbackResult> = _callbacks.asSharedFlow()

    fun launch(context: Context, clientId: String) {
        val random = SecureRandom()
        val verifierBytes = ByteArray(32).also { random.nextBytes(it) }
        val stateBytes = ByteArray(16).also { random.nextBytes(it) }
        val encoder = Base64.getUrlEncoder().withoutPadding()

        val verifier = encoder.encodeToString(verifierBytes)
        val state = encoder.encodeToString(stateBytes)
        val challenge = encoder.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
        )

        pendingVerifier = verifier
        pendingState = state

        val uri = Uri.parse(AUTH_URL).buildUpon()
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("scope", "identify")
            .appendQueryParameter("state", state)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .build()

        CustomTabsIntent.Builder().build().launchUrl(context, uri)
    }

    fun handleRedirectUri(uri: Uri?): Boolean {
        if (uri == null || uri.scheme != "app.hipuppy" || uri.host != "oauth") return false
        val code = uri.getQueryParameter("code") ?: return false
        val state = uri.getQueryParameter("state")
        val expectedState = pendingState
        val verifier = pendingVerifier ?: return false
        if (expectedState != null && state != expectedState) return false

        pendingVerifier = null
        pendingState = null
        _callbacks.tryEmit(DiscordCallbackResult(code = code, codeVerifier = verifier, redirectUri = REDIRECT_URI))
        return true
    }
}
