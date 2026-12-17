//! Passkeys: passkey-only sign-up (gated by proof of work), sign-in, and
//! adding/removing passkeys on an existing account.
//!
//! Clients add the WebAuthn PRF extension to the options themselves (salt:
//! SHA-256("hi puppy! prf v1")) and use the output to wrap the account root
//! key; the server never sees PRF output.

use axum::Json;
use axum::extract::{Path, State};
use hipuppy_db::{accounts, auth as dbauth};
use serde::{Deserialize, Serialize};
use uuid::Uuid;
use webauthn_rs::prelude::{
    CreationChallengeResponse, Passkey, PasskeyAuthentication, PasskeyRegistration, PublicKeyCredential,
    RegisterPublicKeyCredential, RequestChallengeResponse,
};

use super::{Authed, issue_session, put_ceremony, take_ceremony};
use crate::error::{ApiError, ApiResult};
use crate::state::AppState;
use crate::wire::{AccountBundle, OK, Ok, Platform, SessionOut};

fn wa_err(e: webauthn_rs::prelude::WebauthnError) -> ApiError {
    tracing::debug!(?e, "webauthn rejected");
    ApiError::Forbidden("passkey_failed", "that passkey didn't check out")
}

fn to_json<T: Serialize>(v: &T) -> ApiResult<serde_json::Value> {
    serde_json::to_value(v).map_err(|e| ApiError::Internal(e.into()))
}

fn from_json<T: serde::de::DeserializeOwned>(v: serde_json::Value) -> ApiResult<T> {
    serde_json::from_value(v).map_err(|e| ApiError::Internal(e.into()))
}

// Sign-up -------------------------------------------------------------------------

#[derive(Deserialize)]
pub struct SignupStartIn {
    username: String,
    pow_challenge: String,
    pow_nonce: u64,
}

#[derive(Serialize)]
pub struct StartOut<T> {
    ceremony: Uuid,
    options: T,
}

#[derive(Serialize, Deserialize)]
struct SignupState {
    account: Uuid,
    username: String,
    reg: PasskeyRegistration,
}

pub async fn signup_start(State(s): State<AppState>, Json(r): Json<SignupStartIn>) -> ApiResult<Json<StartOut<CreationChallengeResponse>>> {
    let mut tx = s.tx().await?;
    super::session::spend_pow(&mut tx, &s, &r.pow_challenge, r.pow_nonce).await?;
    let username = super::precheck_username(&mut tx, &r.username).await?;
    let account = Uuid::now_v7();
    let (options, reg) = s
        .webauthn
        .start_passkey_registration(account, username.as_str(), &username.to_string(), None)
        .map_err(wa_err)?;
    let ceremony = put_ceremony(&mut tx, "passkey_signup", &SignupState { account, username: username.as_str().into(), reg }).await?;
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    Ok(Json(StartOut { ceremony, options }))
}

#[derive(Deserialize)]
pub struct SignupFinishIn {
    ceremony: Uuid,
    credential: RegisterPublicKeyCredential,
    account: AccountBundle,
}

pub async fn signup_finish(State(s): State<AppState>, Json(r): Json<SignupFinishIn>) -> ApiResult<Json<SessionOut>> {
    let mut tx = s.tx().await?;
    let st: SignupState = take_ceremony(&mut tx, r.ceremony, "passkey_signup").await?;
    if hipuppy_model::Username::parse(&r.account.username).map(|u| u.as_str() != st.username).unwrap_or(true) {
        return Err(ApiError::bad("bad_username", "username changed mid sign-up"));
    }
    let pk = s.webauthn.finish_passkey_registration(&r.credential, &st.reg).map_err(wa_err)?;
    super::create_account(&mut tx, &s, st.account, &r.account, None).await?;
    dbauth::add_passkey(&mut tx, st.account, pk.cred_id().as_ref(), &to_json(&pk)?).await?;
    let out = issue_session(&mut tx, st.account, r.account.platform).await?;
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    Ok(Json(out))
}

// Sign-in ---------------------------------------------------------------------------

#[derive(Deserialize)]
pub struct LoginStartIn {
    username: String,
}

#[derive(Serialize, Deserialize)]
struct LoginState {
    account: Uuid,
    auth: PasskeyAuthentication,
}

async fn passkeys(c: &mut hipuppy_db::PgConnection, account: Uuid) -> ApiResult<Vec<Passkey>> {
    dbauth::passkeys_of(c, account).await?.into_iter().map(|p| from_json(p.passkey)).collect()
}

pub async fn login_start(State(s): State<AppState>, Json(r): Json<LoginStartIn>) -> ApiResult<Json<StartOut<RequestChallengeResponse>>> {
    let username = hipuppy_model::Username::parse(&r.username).map_err(|_| ApiError::NotFound)?;
    let mut c = s.conn().await?;
    let account = accounts::by_username(&mut c, username.as_str()).await?.ok_or(ApiError::NotFound)?;
    let keys = passkeys(&mut c, account.id).await?;
    if keys.is_empty() {
        return Err(ApiError::bad("no_passkeys", "that account doesn't use passkeys"));
    }
    let (options, auth) = s.webauthn.start_passkey_authentication(&keys).map_err(wa_err)?;
    let ceremony = put_ceremony(&mut c, "passkey_login", &LoginState { account: account.id, auth }).await?;
    Ok(Json(StartOut { ceremony, options }))
}

#[derive(Deserialize)]
pub struct LoginFinishIn {
    ceremony: Uuid,
    credential: PublicKeyCredential,
    #[serde(default)]
    platform: Platform,
}

pub async fn login_finish(State(s): State<AppState>, Json(r): Json<LoginFinishIn>) -> ApiResult<Json<SessionOut>> {
    let mut tx = s.tx().await?;
    let st: LoginState = take_ceremony(&mut tx, r.ceremony, "passkey_login").await?;
    let result = s.webauthn.finish_passkey_authentication(&r.credential, &st.auth).map_err(wa_err)?;
    for row in dbauth::passkeys_of(&mut tx, st.account).await? {
        let mut pk: Passkey = from_json(row.passkey)?;
        if pk.cred_id() == result.cred_id() {
            pk.update_credential(&result);
            dbauth::update_passkey(&mut tx, &row.credential_id, &to_json(&pk)?).await?;
        }
    }
    let out = issue_session(&mut tx, st.account, r.platform).await?;
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    Ok(Json(out))
}

// Managing passkeys (signed in) ------------------------------------------------------------

#[derive(Serialize, Deserialize)]
struct AddState {
    account: Uuid,
    reg: PasskeyRegistration,
}

pub async fn add_start(State(s): State<AppState>, a: Authed) -> ApiResult<Json<StartOut<CreationChallengeResponse>>> {
    let mut c = s.conn().await?;
    let username = accounts::username_of(&mut c, a.account).await?.unwrap_or_else(|| "hi puppy!".into());
    let existing = passkeys(&mut c, a.account).await?.iter().map(|p| p.cred_id().clone()).collect::<Vec<_>>();
    let (options, reg) = s
        .webauthn
        .start_passkey_registration(a.account, &username, &format!("@{username}"), Some(existing))
        .map_err(wa_err)?;
    let ceremony = put_ceremony(&mut c, "passkey_add", &AddState { account: a.account, reg }).await?;
    Ok(Json(StartOut { ceremony, options }))
}

#[derive(Deserialize)]
pub struct AddFinishIn {
    ceremony: Uuid,
    credential: RegisterPublicKeyCredential,
}

#[derive(Serialize)]
pub struct AddFinishOut {
    id: Uuid,
    /// Base64url credential id, for naming a passkey wrap.
    credential: String,
}

pub async fn add_finish(State(s): State<AppState>, a: Authed, Json(r): Json<AddFinishIn>) -> ApiResult<Json<AddFinishOut>> {
    let mut tx = s.tx().await?;
    let st: AddState = take_ceremony(&mut tx, r.ceremony, "passkey_add").await?;
    if st.account != a.account {
        return Err(ApiError::Unauthorized);
    }
    let pk = s.webauthn.finish_passkey_registration(&r.credential, &st.reg).map_err(wa_err)?;
    let cred: &[u8] = pk.cred_id().as_ref();
    let id = dbauth::add_passkey(&mut tx, a.account, cred, &to_json(&pk)?)
        .await
        .map_err(|e| super::unique_violation_to_conflict(e, "passkey_exists", "that passkey is already registered"))?;
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    Ok(Json(AddFinishOut { id, credential: hipuppy_crypto::b64::encode(cred) }))
}

#[derive(Serialize)]
pub struct PasskeyOut {
    id: Uuid,
    credential: String,
    created_at: jiff::Timestamp,
    last_used_at: Option<jiff::Timestamp>,
}

pub async fn list(State(s): State<AppState>, a: Authed) -> ApiResult<Json<Vec<PasskeyOut>>> {
    let mut c = s.conn().await?;
    Ok(Json(
        dbauth::passkeys_of(&mut c, a.account)
            .await?
            .into_iter()
            .map(|p| PasskeyOut {
                id: p.id,
                credential: hipuppy_crypto::b64::encode(&p.credential_id),
                created_at: p.created_at.to_jiff(),
                last_used_at: p.last_used_at.map(|t| t.to_jiff()),
            })
            .collect(),
    ))
}

pub async fn remove(State(s): State<AppState>, a: Authed, Path(id): Path<Uuid>) -> ApiResult<Json<Ok>> {
    let mut tx = s.tx().await?;
    if dbauth::login_method_count(&mut tx, a.account).await? <= 1 {
        return Err(ApiError::Conflict("last_login_method", "that's your only way to sign in"));
    }
    let cred = dbauth::delete_passkey(&mut tx, a.account, id).await?.ok_or(ApiError::NotFound)?;
    accounts::delete_wrap(&mut tx, a.account, "passkey", Some(&hipuppy_crypto::b64::encode(&cred))).await?;
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    Ok(Json(OK))
}
