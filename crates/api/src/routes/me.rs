//! The signed-in account: profile, username, keys, sessions, blocks,
//! notices, people lookup, data export and deletion.

use axum::Json;
use axum::extract::{Path, State};
use hipuppy_crypto::keys::{PublicIdentity, Unlocker};
use hipuppy_db::{accounts, auth as dbauth};
use hipuppy_model::Username;
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::auth::{Authed, check_wrap, key_bundle};
use crate::error::{ApiError, ApiResult};
use crate::state::AppState;
use crate::wire::{B64, KeyBundle, OK, Ok, Wrap, check_sealed_opt};

#[derive(Serialize)]
pub struct LoginMethods {
    password: bool,
    passkeys: usize,
    oauth: Vec<String>,
}

#[derive(Serialize)]
pub struct MeOut {
    account_id: Uuid,
    username: Option<String>,
    created_at: jiff::Timestamp,
    public_identity: PublicIdentity,
    sealed_profile: Option<B64>,
    login: LoginMethods,
}

pub async fn get_me(State(s): State<AppState>, a: Authed) -> ApiResult<Json<MeOut>> {
    let mut c = s.conn().await?;
    let acc = accounts::get(&mut c, a.account).await?.ok_or(ApiError::Unauthorized)?;
    Ok(Json(MeOut {
        account_id: acc.id,
        username: accounts::username_of(&mut c, a.account).await?,
        created_at: acc.created_at.to_jiff(),
        public_identity: PublicIdentity { sign: acc.sign_pk, enc: acc.enc_pk, binding: acc.enc_binding },
        sealed_profile: acc.sealed_profile.map(B64),
        login: LoginMethods {
            password: dbauth::password_login_of(&mut c, a.account).await?.is_some(),
            passkeys: dbauth::passkeys_of(&mut c, a.account).await?.len(),
            oauth: dbauth::oauth_providers_of(&mut c, a.account).await?,
        },
    }))
}

#[derive(Deserialize)]
pub struct UsernameIn {
    username: String,
}

pub async fn set_username(State(s): State<AppState>, a: Authed, Json(r): Json<UsernameIn>) -> ApiResult<Json<Ok>> {
    let u = Username::parse(&r.username).map_err(|e| ApiError::bad("bad_username", e.to_string()))?;
    let mut tx = s.tx().await?;
    match accounts::set_username(&mut tx, a.account, u.as_str()).await {
        Ok(accounts::ClaimUsername::Ok) => {}
        Ok(_) => return Err(ApiError::Conflict("username_taken", "that username is taken")),
        Err(e) => return Err(crate::auth::unique_violation_to_conflict(e, "username_taken", "that username is taken")),
    }
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    Ok(Json(OK))
}

#[derive(Deserialize)]
pub struct ProfileIn {
    sealed_profile: Option<B64>,
}

pub async fn set_profile(State(s): State<AppState>, a: Authed, Json(r): Json<ProfileIn>) -> ApiResult<Json<Ok>> {
    check_sealed_opt(&r.sealed_profile)?;
    let mut c = s.conn().await?;
    accounts::set_profile(&mut c, a.account, r.sealed_profile.as_deref()).await?;
    Ok(Json(OK))
}

pub async fn keys(State(s): State<AppState>, a: Authed) -> ApiResult<Json<KeyBundle>> {
    let mut c = s.conn().await?;
    Ok(Json(key_bundle(&mut c, a.account).await?))
}

/// Adds or replaces a wrapped account root key (e.g. after setting up a
/// passkey with PRF). Recovery wraps change through `/me/recovery`.
pub async fn put_wrap(State(s): State<AppState>, a: Authed, Json(w): Json<Wrap>) -> ApiResult<Json<Ok>> {
    check_wrap(&w)?;
    if w.unlocker == Unlocker::Recovery {
        return Err(ApiError::bad("bad_wrap", "use /me/recovery to change the recovery code"));
    }
    let mut c = s.conn().await?;
    if w.unlocker == Unlocker::Password && dbauth::password_login_of(&mut c, a.account).await?.is_none() {
        return Err(ApiError::bad("no_password", "this account doesn't use a password"));
    }
    if accounts::wraps(&mut c, a.account).await?.len() >= crate::auth::MAX_WRAPS {
        return Err(ApiError::bad("bad_wrap", "too many wrapped keys"));
    }
    accounts::put_wrap(&mut c, a.account, w.unlocker.as_str(), w.credential.as_deref(), &w.wrapped).await?;
    Ok(Json(OK))
}

#[derive(Deserialize)]
pub struct WrapRef {
    unlocker: Unlocker,
    #[serde(default)]
    credential: Option<String>,
}

pub async fn delete_wrap(State(s): State<AppState>, a: Authed, Json(w): Json<WrapRef>) -> ApiResult<Json<Ok>> {
    if w.unlocker == Unlocker::Recovery {
        return Err(ApiError::bad("bad_wrap", "the recovery wrap can't be removed"));
    }
    let mut c = s.conn().await?;
    accounts::delete_wrap(&mut c, a.account, w.unlocker.as_str(), w.credential.as_deref()).await?;
    Ok(Json(OK))
}

#[derive(Deserialize)]
pub struct RecoveryIn {
    recovery_pk: String,
    wrap: Wrap,
}

/// Replaces the recovery code (new public key + new wrap, atomically).
pub async fn rotate_recovery(State(s): State<AppState>, a: Authed, Json(r): Json<RecoveryIn>) -> ApiResult<Json<Ok>> {
    if r.wrap.unlocker != Unlocker::Recovery {
        return Err(ApiError::bad("bad_wrap", "expected a recovery wrap"));
    }
    check_wrap(&r.wrap)?;
    hipuppy_crypto::b64::decode32(&r.recovery_pk).map_err(|_| ApiError::bad("bad_recovery_key", "recovery key is malformed"))?;
    let mut tx = s.tx().await?;
    hipuppy_db::sqlx::query("UPDATE accounts SET recovery_pk = $2 WHERE id = $1")
        .bind(a.account)
        .bind(&r.recovery_pk)
        .execute(&mut *tx)
        .await
        .map_err(hipuppy_db::DbError::from)?;
    accounts::put_wrap(&mut tx, a.account, "recovery", None, &r.wrap.wrapped).await?;
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    Ok(Json(OK))
}

#[derive(Serialize)]
pub struct SessionInfo {
    id: Uuid,
    platform: String,
    current: bool,
    created_at: jiff::Timestamp,
    last_seen_at: jiff::Timestamp,
}

pub async fn sessions(State(s): State<AppState>, a: Authed) -> ApiResult<Json<Vec<SessionInfo>>> {
    let mut c = s.conn().await?;
    Ok(Json(
        dbauth::sessions_of(&mut c, a.account)
            .await?
            .into_iter()
            .map(|r| SessionInfo {
                id: r.id,
                platform: r.platform,
                current: r.id == a.session,
                created_at: r.created_at.to_jiff(),
                last_seen_at: r.last_seen_at.to_jiff(),
            })
            .collect(),
    ))
}

pub async fn end_session(State(s): State<AppState>, a: Authed, Path(id): Path<Uuid>) -> ApiResult<Json<Ok>> {
    let mut c = s.conn().await?;
    if !dbauth::delete_session(&mut c, a.account, id).await? {
        return Err(ApiError::NotFound);
    }
    Ok(Json(OK))
}

#[derive(Serialize)]
pub struct NoticeOut {
    id: Uuid,
    kind: String,
    created_at: jiff::Timestamp,
}

pub async fn notices(State(s): State<AppState>, a: Authed) -> ApiResult<Json<Vec<NoticeOut>>> {
    let mut c = s.conn().await?;
    Ok(Json(
        accounts::notices(&mut c, a.account)
            .await?
            .into_iter()
            .map(|n| NoticeOut { id: n.id, kind: n.kind, created_at: n.created_at.to_jiff() })
            .collect(),
    ))
}

pub async fn dismiss_notice(State(s): State<AppState>, a: Authed, Path(id): Path<Uuid>) -> ApiResult<Json<Ok>> {
    let mut c = s.conn().await?;
    accounts::dismiss_notice(&mut c, a.account, id).await?;
    Ok(Json(OK))
}

pub async fn blocks(State(s): State<AppState>, a: Authed) -> ApiResult<Json<Vec<String>>> {
    let mut c = s.conn().await?;
    Ok(Json(accounts::blocked_usernames(&mut c, a.account).await?))
}

async fn resolve(c: &mut hipuppy_db::PgConnection, raw: &str) -> ApiResult<accounts::AccountRow> {
    let u = Username::parse(raw).map_err(|_| ApiError::NotFound)?;
    accounts::by_username(c, u.as_str()).await?.ok_or(ApiError::NotFound)
}

pub async fn block(State(s): State<AppState>, a: Authed, Path(username): Path<String>) -> ApiResult<Json<Ok>> {
    let mut tx = s.tx().await?;
    let other = resolve(&mut tx, &username).await?;
    if other.id == a.account {
        return Err(ApiError::bad("self", "you can't block yourself"));
    }
    accounts::block(&mut tx, a.account, other.id).await?;
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    Ok(Json(OK))
}

pub async fn unblock(State(s): State<AppState>, a: Authed, Path(username): Path<String>) -> ApiResult<Json<Ok>> {
    let mut c = s.conn().await?;
    let other = resolve(&mut c, &username).await?;
    accounts::unblock(&mut c, a.account, other.id).await?;
    Ok(Json(OK))
}

#[derive(Serialize)]
pub struct PersonOut {
    pub account_id: Uuid,
    pub username: String,
    pub public_identity: PublicIdentity,
}

/// Exact-match username lookup. People who blocked you (or whom you
/// blocked) don't exist, as far as this endpoint is concerned.
pub async fn lookup(State(s): State<AppState>, a: Authed, Path(username): Path<String>) -> ApiResult<Json<PersonOut>> {
    let mut c = s.conn().await?;
    let other = resolve(&mut c, &username).await?;
    if accounts::blocked_between(&mut c, a.account, other.id).await? {
        return Err(ApiError::NotFound);
    }
    Ok(Json(PersonOut {
        account_id: other.id,
        username: accounts::username_of(&mut c, other.id).await?.unwrap_or_default(),
        public_identity: PublicIdentity { sign: other.sign_pk, enc: other.enc_pk, binding: other.enc_binding },
    }))
}

// GDPR -------------------------------------------------------------------------------

/// Everything the server holds about the account, as-is. Sealed fields stay
/// sealed; the app decrypts them locally to build a readable export.
pub async fn export(State(s): State<AppState>, a: Authed) -> ApiResult<Json<serde_json::Value>> {
    let mut c = s.conn().await?;
    let me = get_me(State(s.clone()), a).await?.0;
    let keys = key_bundle(&mut c, a.account).await?;
    let sessions = sessions(State(s.clone()), a).await?.0;
    let blocks = accounts::blocked_usernames(&mut c, a.account).await?;
    let mut contexts = Vec::new();
    for ctx in hipuppy_db::contexts::contexts_of(&mut c, a.account).await? {
        contexts.push(super::contexts::export_context(&mut c, a.account, &ctx).await?);
    }
    let requests = super::requests::list(State(s.clone()), a).await?.0;
    Ok(Json(serde_json::json!({
        "format": "hipuppy-export-v1",
        "exported_at": jiff::Timestamp::now(),
        "note": "Fields named sealed_* are end-to-end encrypted. Your app decrypts them locally; the server cannot.",
        "account": me,
        "keys": keys,
        "sessions": sessions,
        "blocked": blocks,
        "requests": requests,
        "contexts": contexts,
    })))
}

#[derive(Deserialize)]
pub struct DeleteIn {
    /// Must equal the account's username (or "delete" if it has none), as a
    /// guard against accidental calls.
    confirm: String,
}

/// Right to be forgotten: deletes the account and everything attached to it,
/// immediately. See docs/security/threat-model.md for what this covers.
pub async fn delete_me(State(s): State<AppState>, a: Authed, Json(r): Json<DeleteIn>) -> ApiResult<Json<Ok>> {
    let mut tx = s.tx().await?;
    let username = accounts::username_of(&mut tx, a.account).await?.unwrap_or_else(|| "delete".into());
    if r.confirm.trim().trim_start_matches('@').to_lowercase() != username {
        return Err(ApiError::bad("confirm_mismatch", "type your username to confirm"));
    }
    accounts::delete(&mut tx, a.account).await?;
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    tracing::info!("account deleted");
    Ok(Json(OK))
}

#[derive(Deserialize)]
pub struct PushIn {
    /// `fcm`, `apns` or `unifiedpush` (token is then the endpoint URL).
    provider: String,
    token: String,
}

/// Registers this device's push token. Pushes are content-free pings.
pub async fn set_push(State(s): State<AppState>, a: Authed, Json(r): Json<PushIn>) -> ApiResult<Json<Ok>> {
    crate::push::validate(&r.provider, &r.token).map_err(|m| ApiError::bad("bad_push", m))?;
    let mut c = s.conn().await?;
    hipuppy_db::sqlx::query(
        "INSERT INTO push_tokens (session_id, provider, token) VALUES ($1, $2, $3)
         ON CONFLICT (session_id) DO UPDATE SET provider = $2, token = $3, updated_at = now()",
    )
    .bind(a.session)
    .bind(&r.provider)
    .bind(&r.token)
    .execute(&mut *c)
    .await
    .map_err(hipuppy_db::DbError::from)?;
    Ok(Json(OK))
}

pub async fn delete_push(State(s): State<AppState>, a: Authed) -> ApiResult<Json<Ok>> {
    let mut c = s.conn().await?;
    hipuppy_db::sqlx::query("DELETE FROM push_tokens WHERE session_id = $1")
        .bind(a.session)
        .execute(&mut *c)
        .await
        .map_err(hipuppy_db::DbError::from)?;
    Ok(Json(OK))
}
