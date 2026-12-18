package app.hipuppy.api

import androidx.annotation.StringRes
import app.hipuppy.R
import uniffi.hipuppy_core.CoreException
import java.io.IOException

class ApiException(
    val code: String,
    val status: Int,
    val serverMessage: String = "",
) : Exception("HTTP $status ($code): $serverMessage")

object ErrorMapper {
    @StringRes
    fun stringResForCode(code: String): Int = when (code) {
        "network" -> R.string.error_network
        "internal" -> R.string.error_internal
        "unauthorized" -> R.string.error_unauthorized
        "not_found" -> R.string.error_not_found
        "rate_limited" -> R.string.error_rate_limited
        "too_large" -> R.string.error_too_large
        "bad_username" -> R.string.error_bad_username
        "username_taken" -> R.string.error_username_taken
        "email_taken" -> R.string.error_email_taken
        "bad_email" -> R.string.error_bad_email
        "bad_credentials" -> R.string.error_bad_credentials
        "bad_totp" -> R.string.error_bad_totp
        "totp_reused" -> R.string.error_totp_reused
        "ceremony_expired" -> R.string.error_ceremony_expired
        "passkey_failed" -> R.string.error_passkey_failed
        "age_required" -> R.string.error_age_required
        "dom_only" -> R.string.error_dom_only
        "sub_only" -> R.string.error_sub_only
        "not_your_mark" -> R.string.error_not_your_mark
        "proof_required" -> R.string.error_proof_required
        "cap_reached" -> R.string.error_cap_reached
        "paused" -> R.string.error_paused
        "ended" -> R.string.error_ended
        "insufficient_points" -> R.string.error_insufficient_points
        "sold_out" -> R.string.error_sold_out
        "stale" -> R.string.error_stale
        "context_exists" -> R.string.error_context_exists
        "request_exists" -> R.string.error_request_exists
        "last_login_method" -> R.string.error_last_login_method
        "already_linked" -> R.string.error_already_linked
        "unlock" -> R.string.error_unlock
        "signature" -> R.string.error_signature
        else -> R.string.error_generic
    }

    @StringRes
    fun stringResForThrowable(t: Throwable): Int = when (t) {
        is ApiException -> stringResForCode(t.code)
        is CoreException.Unlock -> R.string.error_unlock
        is CoreException.Signature -> R.string.error_signature
        is CoreException -> R.string.error_generic
        is IOException -> R.string.error_network
        else -> R.string.error_generic
    }
}
