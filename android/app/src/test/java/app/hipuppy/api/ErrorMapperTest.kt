package app.hipuppy.api

import app.hipuppy.R
import org.junit.Assert.assertEquals
import org.junit.Test
import uniffi.hipuppy_core.CoreException
import java.io.IOException

class ErrorMapperTest {

    @Test
    fun mapsKnownApiErrorCodes() {
        val cases = mapOf(
            "network" to R.string.error_network,
            "internal" to R.string.error_internal,
            "unauthorized" to R.string.error_unauthorized,
            "not_found" to R.string.error_not_found,
            "rate_limited" to R.string.error_rate_limited,
            "too_large" to R.string.error_too_large,
            "bad_username" to R.string.error_bad_username,
            "username_taken" to R.string.error_username_taken,
            "email_taken" to R.string.error_email_taken,
            "bad_email" to R.string.error_bad_email,
            "bad_credentials" to R.string.error_bad_credentials,
            "bad_totp" to R.string.error_bad_totp,
            "totp_reused" to R.string.error_totp_reused,
            "ceremony_expired" to R.string.error_ceremony_expired,
            "passkey_failed" to R.string.error_passkey_failed,
            "age_required" to R.string.error_age_required,
            "dom_only" to R.string.error_dom_only,
            "sub_only" to R.string.error_sub_only,
            "not_your_mark" to R.string.error_not_your_mark,
            "proof_required" to R.string.error_proof_required,
            "cap_reached" to R.string.error_cap_reached,
            "paused" to R.string.error_paused,
            "ended" to R.string.error_ended,
            "insufficient_points" to R.string.error_insufficient_points,
            "sold_out" to R.string.error_sold_out,
            "stale" to R.string.error_stale,
            "context_exists" to R.string.error_context_exists,
            "request_exists" to R.string.error_request_exists,
            "last_login_method" to R.string.error_last_login_method,
            "unlock" to R.string.error_unlock,
            "signature" to R.string.error_signature,
        )
        for ((code, expectedRes) in cases) {
            assertEquals("Code $code", expectedRes, ErrorMapper.stringResForCode(code))
        }
    }

    @Test
    fun unknownCodesFallBackToGeneric() {
        assertEquals(R.string.error_generic, ErrorMapper.stringResForCode("some_future_error"))
        assertEquals(R.string.error_generic, ErrorMapper.stringResForCode(""))
    }

    @Test
    fun mapsThrowablesAppropriately() {
        assertEquals(
            R.string.error_stale,
            ErrorMapper.stringResForThrowable(ApiException("stale", 409, "conflict")),
        )
        assertEquals(
            R.string.error_unlock,
            ErrorMapper.stringResForThrowable(CoreException.Unlock()),
        )
        assertEquals(
            R.string.error_signature,
            ErrorMapper.stringResForThrowable(CoreException.Signature()),
        )
        assertEquals(
            R.string.error_network,
            ErrorMapper.stringResForThrowable(IOException("timeout")),
        )
        assertEquals(
            R.string.error_generic,
            ErrorMapper.stringResForThrowable(IllegalStateException("boom")),
        )
    }
}
