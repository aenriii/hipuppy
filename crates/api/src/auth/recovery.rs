//! Signing in with the recovery code: the client proves it holds the code by
//! signing a challenge with a key derived from it, then unwraps the account
//! root key with the recovery wrap. From there it can set a new password or
//! add a passkey.

use axum::Json;
use axum::extract::State;
use hipuppy_db::accounts;
use rand_core::RngCore;
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use super::{issue_session, put_ceremony, take_ceremony};
use crate::error::{ApiError, ApiResult};
use crate::state::AppState;
use crate::wire::{B64, Platform, SessionOut};

#[derive(Deserialize)]
pub struct StartIn {
    username: String,
}

#[derive(Serialize)]
pub struct StartOut {
    ceremony: Uuid,
    challenge: B64,
}

#[derive(Serialize, Deserialize)]
struct State_ {
    account: Uuid,
    challenge: B64,
}

pub async fn start(State(s): State<AppState>, Json(r): Json<StartIn>) -> ApiResult<Json<StartOut>> {
    let username = hipuppy_model::Username::parse(&r.username).map_err(|_| ApiError::NotFound)?;
    let mut c = s.conn().await?;
    let account = accounts::by_username(&mut c, username.as_str()).await?.ok_or(ApiError::NotFound)?;
    let mut challenge = vec![0u8; 32];
    rand_core::OsRng.fill_bytes(&mut challenge);
    let ceremony = put_ceremony(&mut c, "recovery_login", &State_ { account: account.id, challenge: B64(challenge.clone()) }).await?;
    Ok(Json(StartOut { ceremony, challenge: B64(challenge) }))
}

#[derive(Deserialize)]
pub struct FinishIn {
    ceremony: Uuid,
    signature: B64,
    #[serde(default)]
    platform: Platform,
}

pub async fn finish(State(s): State<AppState>, Json(r): Json<FinishIn>) -> ApiResult<Json<SessionOut>> {
    let mut tx = s.tx().await?;
    let st: State_ = take_ceremony(&mut tx, r.ceremony, "recovery_login").await?;
    let account = accounts::get(&mut tx, st.account).await?.ok_or(ApiError::NotFound)?;
    if account.banned_at.is_some() {
        return Err(ApiError::Forbidden("banned", "this account is suspended"));
    }
    hipuppy_crypto::recovery::verify_challenge(&account.recovery_pk, &st.challenge, &r.signature)
        .map_err(|_| ApiError::Forbidden("bad_credentials", "that recovery code isn't right"))?;
    let out = issue_session(&mut tx, account.id, r.platform).await?;
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    Ok(Json(out))
}
