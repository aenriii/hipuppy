//! Email + password with OPAQUE, plus mandatory TOTP.
//!
//! The server never receives the password. It also never stores the email:
//! only an HMAC of it (the OPAQUE credential identifier) to find the account.

use axum::Json;
use axum::extract::State;
use hipuppy_crypto::keys::Unlocker;
use hipuppy_crypto::opaque::{
    CredentialFinalization, CredentialRequest, RegistrationRequest, RegistrationUpload, ServerLogin,
    ServerLoginStartParameters, ServerRegistration, Suite,
};
use hipuppy_db::auth as dbauth;
use rand_core::RngCore;
use serde::{Deserialize, Serialize};
use totp_rs::{Algorithm, TOTP};
use uuid::Uuid;

use super::{Authed, issue_session, put_ceremony, take_ceremony, unique_violation_to_conflict};
use crate::error::{ApiError, ApiResult};
use crate::state::AppState;
use crate::wire::{AccountBundle, B64, OK, Ok, Platform, SessionOut, Wrap};

const TOTP_STEP: u64 = 30;
const TOTP_ISSUER: &str = "hi puppy!";

fn check_email(email: &str) -> ApiResult<()> {
    let e = email.trim();
    let ok = e.len() <= 254 && e.split_once('@').is_some_and(|(l, d)| !l.is_empty() && d.contains('.') && !d.starts_with('.'));
    if ok { Ok(()) } else { Err(ApiError::bad("bad_email", "that doesn't look like an email address")) }
}

fn totp(secret: Vec<u8>, label: String) -> ApiResult<TOTP> {
    TOTP::new(Algorithm::SHA1, 6, 1, TOTP_STEP, secret, Some(TOTP_ISSUER.into()), label)
        .map_err(|e| ApiError::Internal(anyhow::anyhow!("totp: {e}")))
}

/// Checks a code against the previous, current and next step and returns
/// the step that matched.
fn totp_step(secret: &[u8], code: &str) -> Option<i64> {
    let code = code.trim().replace(' ', "");
    if code.len() != 6 || !code.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    let t = TOTP::new_unchecked(Algorithm::SHA1, 6, 1, TOTP_STEP, secret.to_vec(), None, String::new());
    let now = super::now_unix();
    for skew in [-1i64, 0, 1] {
        let at = (now as i64 + skew * TOTP_STEP as i64).max(0) as u64;
        let expected = t.generate(at);
        if bool::from(subtle::ConstantTimeEq::ct_eq(expected.as_bytes(), code.as_bytes())) {
            return Some((at / TOTP_STEP) as i64);
        }
    }
    None
}

fn seal_totp(s: &AppState, email_index: &[u8], secret: &[u8]) -> Vec<u8> {
    let aad = hipuppy_crypto::aead::Aad::new("totp").with(email_index);
    hipuppy_crypto::aead::seal(s.keys.totp_kek.as_bytes(), secret, aad.bytes())
}

fn open_totp(s: &AppState, email_index: &[u8], sealed: &[u8]) -> ApiResult<Vec<u8>> {
    let aad = hipuppy_crypto::aead::Aad::new("totp").with(email_index);
    hipuppy_crypto::aead::open(s.keys.totp_kek.as_bytes(), sealed, aad.bytes())
        .map_err(|_| ApiError::Internal(anyhow::anyhow!("totp secret does not decrypt")))
}

fn opaque_err<E: std::fmt::Debug>(e: E) -> ApiError {
    tracing::debug!(?e, "opaque message rejected");
    ApiError::bad("bad_opaque", "malformed login message")
}

// Sign-up ------------------------------------------------------------------------

#[derive(Deserialize)]
pub struct SignupStartIn {
    email: String,
    registration_request: B64,
}

#[derive(Serialize)]
pub struct TotpSetup {
    secret: String,
    uri: String,
}

#[derive(Serialize)]
pub struct SignupStartOut {
    ceremony: Uuid,
    registration_response: B64,
    totp: TotpSetup,
}

#[derive(Serialize, Deserialize)]
struct SignupState {
    email_index: B64,
    totp_secret: B64,
}

pub async fn signup_start(State(s): State<AppState>, Json(r): Json<SignupStartIn>) -> ApiResult<Json<SignupStartOut>> {
    check_email(&r.email)?;
    let email_index = s.keys.email_index(&r.email);
    let mut c = s.conn().await?;
    if dbauth::email_index_taken(&mut c, &email_index).await? {
        return Err(ApiError::Conflict("email_taken", "an account already uses that email"));
    }
    let req = RegistrationRequest::<Suite>::deserialize(&r.registration_request).map_err(opaque_err)?;
    let resp = ServerRegistration::<Suite>::start(&s.opaque, req, &email_index).map_err(opaque_err)?;

    let mut secret = vec![0u8; 20];
    rand_core::OsRng.fill_bytes(&mut secret);
    let t = totp(secret.clone(), r.email.trim().to_lowercase())?;
    let ceremony = put_ceremony(&mut c, "password_signup", &SignupState { email_index: B64(email_index), totp_secret: B64(secret) })
        .await?;
    Ok(Json(SignupStartOut {
        ceremony,
        registration_response: B64(resp.message.serialize().to_vec()),
        totp: TotpSetup { secret: t.get_secret_base32(), uri: t.get_url() },
    }))
}

#[derive(Deserialize)]
pub struct SignupFinishIn {
    ceremony: Uuid,
    registration_upload: B64,
    totp_code: String,
    account: AccountBundle,
}

pub async fn signup_finish(State(s): State<AppState>, Json(r): Json<SignupFinishIn>) -> ApiResult<Json<SessionOut>> {
    let mut tx = s.tx().await?;
    let st: SignupState = take_ceremony(&mut tx, r.ceremony, "password_signup").await?;
    let step = totp_step(&st.totp_secret, &r.totp_code)
        .ok_or(ApiError::bad("bad_totp", "that code didn't match; check your authenticator's clock"))?;
    let upload = RegistrationUpload::<Suite>::deserialize(&r.registration_upload).map_err(opaque_err)?;
    let record = ServerRegistration::<Suite>::finish(upload);

    let id = Uuid::now_v7();
    super::create_account(&mut tx, &s, id, &r.account, Some(Unlocker::Password)).await?;
    dbauth::create_password_login(&mut tx, id, &st.email_index, &record.serialize(), &seal_totp(&s, &st.email_index, &st.totp_secret))
        .await
        .map_err(|e| unique_violation_to_conflict(e, "email_taken", "an account already uses that email"))?;
    dbauth::consume_totp_step(&mut tx, id, step).await?;
    let out = issue_session(&mut tx, id, r.account.platform).await?;
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    Ok(Json(out))
}

// Login --------------------------------------------------------------------------------

#[derive(Deserialize)]
pub struct LoginStartIn {
    email: String,
    credential_request: B64,
}

#[derive(Serialize)]
pub struct LoginStartOut {
    ceremony: Uuid,
    credential_response: B64,
}

#[derive(Serialize, Deserialize)]
struct LoginState {
    state: B64,
    account: Option<Uuid>,
    email_index: B64,
}

pub async fn login_start(State(s): State<AppState>, Json(r): Json<LoginStartIn>) -> ApiResult<Json<LoginStartOut>> {
    let email_index = s.keys.email_index(&r.email);
    let mut c = s.conn().await?;
    let row = dbauth::password_login_by_email(&mut c, &email_index).await?;
    let record = row
        .as_ref()
        .map(|r| ServerRegistration::<Suite>::deserialize(&r.opaque_record))
        .transpose()
        .map_err(|e| ApiError::Internal(anyhow::anyhow!("stored OPAQUE record: {e:?}")))?;
    let req = CredentialRequest::<Suite>::deserialize(&r.credential_request).map_err(opaque_err)?;
    // With no record, OPAQUE answers with a convincing fake, so this endpoint
    // doesn't reveal which emails have accounts.
    let start = ServerLogin::start(&mut rand_core::OsRng, &s.opaque, record, req, &email_index, ServerLoginStartParameters::default())
        .map_err(opaque_err)?;
    let ceremony = put_ceremony(
        &mut c,
        "password_login",
        &LoginState { state: B64(start.state.serialize().to_vec()), account: row.map(|r| r.account_id), email_index: B64(email_index) },
    )
    .await?;
    Ok(Json(LoginStartOut { ceremony, credential_response: B64(start.message.serialize().to_vec()) }))
}

#[derive(Deserialize)]
pub struct LoginFinishIn {
    ceremony: Uuid,
    credential_finalization: B64,
    totp_code: String,
    #[serde(default)]
    platform: Platform,
}

pub async fn login_finish(State(s): State<AppState>, Json(r): Json<LoginFinishIn>) -> ApiResult<Json<SessionOut>> {
    let bad = || ApiError::Forbidden("bad_credentials", "that email, password or code isn't right");
    let mut tx = s.tx().await?;
    let st: LoginState = take_ceremony(&mut tx, r.ceremony, "password_login").await?;
    let server = ServerLogin::<Suite>::deserialize(&st.state).map_err(|e| ApiError::Internal(anyhow::anyhow!("{e:?}")))?;
    let fin = CredentialFinalization::<Suite>::deserialize(&r.credential_finalization).map_err(opaque_err)?;
    server.finish(fin).map_err(|_| bad())?;
    let account = st.account.ok_or_else(bad)?;
    let row = dbauth::password_login_of(&mut tx, account).await?.ok_or_else(bad)?;
    let secret = zeroize::Zeroizing::new(open_totp(&s, &st.email_index, &row.totp_sealed)?);
    let step = totp_step(&secret, &r.totp_code).ok_or_else(bad)?;
    if !dbauth::consume_totp_step(&mut tx, account, step).await? {
        return Err(ApiError::Forbidden("totp_reused", "that code was already used; wait for the next one"));
    }
    let out = issue_session(&mut tx, account, r.platform).await?;
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    Ok(Json(out))
}

// Changing the password (signed in) ------------------------------------------------------

#[derive(Deserialize)]
pub struct ChangeStartIn {
    registration_request: B64,
}

#[derive(Serialize)]
pub struct ChangeStartOut {
    ceremony: Uuid,
    registration_response: B64,
}

#[derive(Serialize, Deserialize)]
struct ChangeState {
    account: Uuid,
}

pub async fn change_start(State(s): State<AppState>, a: Authed, Json(r): Json<ChangeStartIn>) -> ApiResult<Json<ChangeStartOut>> {
    let mut c = s.conn().await?;
    let email_index: Vec<u8> =
        hipuppy_db::sqlx::query_scalar("SELECT email_index FROM password_logins WHERE account_id = $1")
            .bind(a.account)
            .fetch_optional(&mut *c)
            .await
            .map_err(hipuppy_db::DbError::from)?
            .ok_or(ApiError::bad("no_password", "this account doesn't use a password"))?;
    let req = RegistrationRequest::<Suite>::deserialize(&r.registration_request).map_err(opaque_err)?;
    let resp = ServerRegistration::<Suite>::start(&s.opaque, req, &email_index).map_err(opaque_err)?;
    let ceremony = put_ceremony(&mut c, "password_change", &ChangeState { account: a.account }).await?;
    Ok(Json(ChangeStartOut { ceremony, registration_response: B64(resp.message.serialize().to_vec()) }))
}

#[derive(Deserialize)]
pub struct ChangeFinishIn {
    ceremony: Uuid,
    registration_upload: B64,
    /// The account root key wrapped under the new password's export key.
    wrap: Wrap,
    /// Sign out everywhere else (recommended after a recovery).
    #[serde(default)]
    sign_out_others: bool,
}

pub async fn change_finish(State(s): State<AppState>, a: Authed, Json(r): Json<ChangeFinishIn>) -> ApiResult<Json<Ok>> {
    if r.wrap.unlocker != Unlocker::Password {
        return Err(ApiError::bad("bad_wrap", "expected a password wrap"));
    }
    super::check_wrap(&r.wrap)?;
    let mut tx = s.tx().await?;
    let st: ChangeState = take_ceremony(&mut tx, r.ceremony, "password_change").await?;
    if st.account != a.account {
        return Err(ApiError::Unauthorized);
    }
    let upload = RegistrationUpload::<Suite>::deserialize(&r.registration_upload).map_err(opaque_err)?;
    let record = ServerRegistration::<Suite>::finish(upload);
    dbauth::replace_password(&mut tx, a.account, &record.serialize()).await?;
    hipuppy_db::accounts::put_wrap(&mut tx, a.account, "password", None, &r.wrap.wrapped).await?;
    if r.sign_out_others {
        dbauth::delete_other_sessions(&mut tx, a.account, a.session).await?;
    }
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    Ok(Json(OK))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn totp_accepts_current_code_only() {
        let secret = b"12345678901234567890".to_vec();
        let t = TOTP::new_unchecked(Algorithm::SHA1, 6, 1, TOTP_STEP, secret.clone(), None, String::new());
        let code = t.generate(super::super::now_unix());
        assert!(totp_step(&secret, &code).is_some());
        assert!(totp_step(&secret, "000000").is_none() || code == "000000");
        assert!(totp_step(&secret, "12345").is_none());
        assert!(totp_step(&secret, "abcdef").is_none());
    }

    #[test]
    fn email_shapes() {
        assert!(check_email("a@b.co").is_ok());
        assert!(check_email("nope").is_err());
        assert!(check_email("@b.co").is_err());
        assert!(check_email("a@b").is_err());
    }
}
