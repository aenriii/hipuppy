use axum::Json;
use axum::extract::State;
use hipuppy_db::auth as dbauth;
use serde::{Deserialize, Serialize};

use super::{Authed, new_tokens, token_hash};
use crate::error::{ApiError, ApiResult};
use crate::state::AppState;
use crate::wire::{OK, Ok};

#[derive(Deserialize)]
pub struct RefreshIn {
    refresh_token: String,
}

#[derive(Serialize)]
pub struct TokensOut {
    access_token: String,
    access_expires_at: jiff::Timestamp,
    refresh_token: String,
    refresh_expires_at: jiff::Timestamp,
}

/// Rotates a refresh token. Reusing an old one kills the session.
pub async fn refresh(State(s): State<AppState>, Json(r): Json<RefreshIn>) -> ApiResult<Json<TokensOut>> {
    let t = new_tokens();
    let mut tx = s.tx().await?;
    let out = dbauth::rotate_refresh(
        &mut tx,
        &token_hash(&r.refresh_token),
        dbauth::NewTokens {
            access_hash: &token_hash(&t.access),
            access_expires: hipuppy_db::ts(t.access_expires),
            refresh_hash: &token_hash(&t.refresh),
            refresh_expires: hipuppy_db::ts(t.refresh_expires),
        },
    )
    .await?;
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    match out {
        dbauth::Refresh::Rotated { .. } => Ok(Json(TokensOut {
            access_token: t.access,
            access_expires_at: t.access_expires,
            refresh_token: t.refresh,
            refresh_expires_at: t.refresh_expires,
        })),
        dbauth::Refresh::Reused => {
            tracing::warn!("refresh token reuse detected; session revoked");
            Err(ApiError::Unauthorized)
        }
        dbauth::Refresh::Invalid => Err(ApiError::Unauthorized),
    }
}

pub async fn logout(State(s): State<AppState>, a: Authed) -> ApiResult<Json<Ok>> {
    let mut c = s.conn().await?;
    dbauth::delete_session(&mut c, a.account, a.session).await?;
    Ok(Json(OK))
}

#[derive(Serialize)]
pub struct PowOut {
    challenge: String,
    difficulty: u8,
}

/// A fresh proof-of-work challenge for passkey sign-up.
pub async fn pow(State(s): State<AppState>) -> Json<PowOut> {
    let d = s.config.pow_difficulty;
    Json(PowOut { challenge: hipuppy_crypto::pow::issue(s.keys.pow.as_bytes(), d, super::now_unix() + 600), difficulty: d })
}

/// Verifies and spends a PoW solution.
pub async fn spend_pow(c: &mut hipuppy_db::PgConnection, s: &AppState, challenge: &str, nonce: u64) -> ApiResult<()> {
    hipuppy_crypto::pow::verify(s.keys.pow.as_bytes(), challenge, nonce, super::now_unix())
        .map_err(|_| ApiError::bad("bad_pow", "proof of work is invalid or expired"))?;
    let raw = hipuppy_crypto::b64::decode(challenge)?;
    let expires = i64::from_be_bytes(raw[..8].try_into().map_err(|_| ApiError::bad("bad_pow", "malformed"))?);
    if !dbauth::spend_pow(c, &token_hash(challenge), expires).await? {
        return Err(ApiError::bad("bad_pow", "that challenge was already used"));
    }
    Ok(())
}
