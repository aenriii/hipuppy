//! Sign-in: tokens, the session extractor, and account creation shared by
//! every sign-up method.

pub mod oauth;
pub mod passkey;
pub mod password;
pub mod recovery;
pub mod session;

use axum::extract::FromRequestParts;
use axum::http::request::Parts;
use hipuppy_crypto::keys::Unlocker;
use hipuppy_db::{PgConnection, accounts, auth as dbauth};
use hipuppy_model::Username;
use rand_core::RngCore;
use sha2::{Digest, Sha256};
use uuid::Uuid;

use crate::error::{ApiError, ApiResult};
use crate::state::AppState;
use crate::wire::{AccountBundle, B64, KeyBundle, Platform, SessionOut, Wrap};

pub const ACCESS_TTL_SECS: i64 = 60 * 60;
pub const REFRESH_TTL_SECS: i64 = 60 * 60 * 24 * 60;
pub const CEREMONY_TTL_SECS: i64 = 5 * 60;

pub fn random_token() -> String {
    let mut b = [0u8; 32];
    rand_core::OsRng.fill_bytes(&mut b);
    hipuppy_crypto::b64::encode(b)
}

pub fn token_hash(token: &str) -> Vec<u8> {
    Sha256::digest(token.as_bytes()).to_vec()
}

pub fn now_unix() -> u64 {
    jiff::Timestamp::now().as_second().max(0) as u64
}

fn after(secs: i64) -> jiff::Timestamp {
    jiff::Timestamp::now() + jiff::SignedDuration::from_secs(secs)
}

pub struct Tokens {
    pub access: String,
    pub access_expires: jiff::Timestamp,
    pub refresh: String,
    pub refresh_expires: jiff::Timestamp,
}

pub fn new_tokens() -> Tokens {
    Tokens {
        access: random_token(),
        access_expires: after(ACCESS_TTL_SECS),
        refresh: random_token(),
        refresh_expires: after(REFRESH_TTL_SECS),
    }
}

/// An authenticated request.
#[derive(Debug, Clone, Copy)]
pub struct Authed {
    pub account: Uuid,
    pub session: Uuid,
}

impl FromRequestParts<AppState> for Authed {
    type Rejection = ApiError;

    async fn from_request_parts(parts: &mut Parts, state: &AppState) -> Result<Self, Self::Rejection> {
        let header = parts
            .headers
            .get(axum::http::header::AUTHORIZATION)
            .and_then(|v| v.to_str().ok())
            .ok_or(ApiError::Unauthorized)?;
        let token = header.strip_prefix("Bearer ").ok_or(ApiError::Unauthorized)?.trim();
        if token.len() != 43 {
            return Err(ApiError::Unauthorized);
        }
        let mut c = state.conn().await?;
        let s = dbauth::session_by_access(&mut c, &token_hash(token)).await?.ok_or(ApiError::Unauthorized)?;
        Ok(Authed { account: s.account_id, session: s.id })
    }
}

pub async fn key_bundle(c: &mut PgConnection, account: Uuid) -> ApiResult<KeyBundle> {
    let a = accounts::get(c, account).await?.ok_or(ApiError::NotFound)?;
    let wraps = accounts::wraps(c, account)
        .await?
        .into_iter()
        .filter_map(|w| {
            Some(Wrap { unlocker: Unlocker::parse(&w.unlocker)?, credential: w.credential, wrapped: B64(w.wrapped) })
        })
        .collect();
    Ok(KeyBundle {
        account_id: a.id,
        public_identity: hipuppy_crypto::keys::PublicIdentity { sign: a.sign_pk, enc: a.enc_pk, binding: a.enc_binding },
        sealed_identity: B64(a.sealed_identity),
        wraps,
    })
}

/// Creates a session and returns tokens plus the account's key bundle.
pub async fn issue_session(c: &mut PgConnection, account: Uuid, platform: Platform) -> ApiResult<SessionOut> {
    let t = new_tokens();
    let session = dbauth::create_session(
        c,
        account,
        platform.as_str(),
        dbauth::NewTokens {
            access_hash: &token_hash(&t.access),
            access_expires: hipuppy_db::ts(t.access_expires),
            refresh_hash: &token_hash(&t.refresh),
            refresh_expires: hipuppy_db::ts(t.refresh_expires),
        },
    )
    .await?;
    Ok(SessionOut {
        access_token: t.access,
        access_expires_at: t.access_expires,
        refresh_token: t.refresh,
        refresh_expires_at: t.refresh_expires,
        session_id: session,
        keys: key_bundle(c, account).await?,
    })
}

pub const MAX_WRAPS: usize = 12;

pub fn check_wrap(w: &Wrap) -> ApiResult<()> {
    // A wrapped 32-byte key is 32 + AEAD overhead.
    if w.wrapped.len() != 32 + hipuppy_crypto::aead::OVERHEAD {
        return Err(ApiError::bad("bad_wrap", "wrapped key has the wrong size"));
    }
    match (w.unlocker, &w.credential) {
        (Unlocker::Passkey, Some(c)) if !c.is_empty() && c.len() <= 1400 => Ok(()),
        (Unlocker::Passkey, _) => Err(ApiError::bad("bad_wrap", "passkey wraps name their credential")),
        (_, None) => Ok(()),
        (_, Some(_)) => Err(ApiError::bad("bad_wrap", "only passkey wraps name a credential")),
    }
}

/// Validates a sign-up bundle and creates the account inside `c` (which
/// should be a transaction). `required` names an unlocker that must be
/// wrapped (e.g. `password` for email sign-ups).
pub async fn create_account(
    c: &mut PgConnection,
    state: &AppState,
    id: Uuid,
    b: &AccountBundle,
    required: Option<Unlocker>,
) -> ApiResult<()> {
    if !b.age_confirmed {
        return Err(ApiError::bad("age_required", "hi puppy! is for adults (18+) only"));
    }
    if b.terms_version < state.config.terms_version {
        return Err(ApiError::bad("terms_outdated", "please accept the current terms"));
    }
    let username = Username::parse(&b.username).map_err(|e| ApiError::bad("bad_username", e.to_string()))?;
    b.public_identity.verify().map_err(|_| ApiError::bad("bad_identity", "identity keys don't verify"))?;
    hipuppy_crypto::b64::decode32(&b.recovery_pk).map_err(|_| ApiError::bad("bad_recovery_key", "recovery key is malformed"))?;
    if b.sealed_identity.len() != 32 + hipuppy_crypto::aead::OVERHEAD {
        return Err(ApiError::bad("bad_identity", "sealed identity has the wrong size"));
    }
    if b.wraps.len() > MAX_WRAPS {
        return Err(ApiError::bad("bad_wrap", "too many wrapped keys"));
    }
    for w in &b.wraps {
        check_wrap(w)?;
    }
    if !b.wraps.iter().any(|w| w.unlocker == Unlocker::Recovery) {
        return Err(ApiError::bad("recovery_required", "a recovery code wrap is required"));
    }
    if let Some(req) = required {
        if !b.wraps.iter().any(|w| w.unlocker == req) {
            return Err(ApiError::bad("wrap_required", format!("a {} wrap is required", req.as_str())));
        }
    }

    accounts::create(
        c,
        accounts::NewAccount {
            id,
            sign_pk: &b.public_identity.sign,
            enc_pk: &b.public_identity.enc,
            enc_binding: &b.public_identity.binding,
            sealed_identity: &b.sealed_identity,
            recovery_pk: &b.recovery_pk,
            terms_version: b.terms_version,
        },
    )
    .await?;
    match accounts::set_username(c, id, username.as_str()).await? {
        accounts::ClaimUsername::Ok => {}
        accounts::ClaimUsername::Taken => return Err(ApiError::Conflict("username_taken", "that username is taken")),
        accounts::ClaimUsername::CoolingDown => {
            return Err(ApiError::Conflict("username_taken", "that username is taken"));
        }
    }
    for w in &b.wraps {
        accounts::put_wrap(c, id, w.unlocker.as_str(), w.credential.as_deref(), &w.wrapped).await?;
    }
    Ok(())
}

/// Rejects usernames that are invalid or unavailable, before a ceremony starts.
pub async fn precheck_username(c: &mut PgConnection, raw: &str) -> ApiResult<Username> {
    let u = Username::parse(raw).map_err(|e| ApiError::bad("bad_username", e.to_string()))?;
    let taken: bool = hipuppy_db::sqlx::query_scalar(
        "SELECT EXISTS (SELECT 1 FROM usernames WHERE username = $1)
             OR EXISTS (SELECT 1 FROM username_cooldowns WHERE username = $1 AND until > now())",
    )
    .bind(u.as_str())
    .fetch_one(&mut *c)
    .await
    .map_err(hipuppy_db::DbError::from)?;
    if taken {
        return Err(ApiError::Conflict("username_taken", "that username is taken"));
    }
    Ok(u)
}

pub async fn put_ceremony<T: serde::Serialize>(c: &mut PgConnection, kind: &str, state: &T) -> ApiResult<Uuid> {
    let bytes = serde_json::to_vec(state).map_err(anyhow::Error::from)?;
    Ok(dbauth::put_ceremony(c, kind, &bytes, CEREMONY_TTL_SECS).await?)
}

pub async fn take_ceremony<T: serde::de::DeserializeOwned>(c: &mut PgConnection, id: Uuid, kind: &str) -> ApiResult<T> {
    let bytes = dbauth::take_ceremony(c, id, kind)
        .await?
        .ok_or(ApiError::bad("ceremony_expired", "that took too long; please start again"))?;
    serde_json::from_slice(&bytes).map_err(|e| ApiError::Internal(e.into()))
}

pub fn unique_violation_to_conflict(e: hipuppy_db::DbError, code: &'static str, msg: &'static str) -> ApiError {
    if e.is_unique_violation() { ApiError::Conflict(code, msg) } else { e.into() }
}
