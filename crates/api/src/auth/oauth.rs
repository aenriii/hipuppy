//! Sign in with Google, Apple or Discord.
//!
//! Mobile apps use the platforms' native sign-in and send us the ID token;
//! we verify it against the provider's published keys. Discord has no ID
//! tokens, so the client runs authorization code + PKCE and hands us the code.
//! Either way we keep only an HMAC of `(provider, subject)`: no email, no
//! name, no avatar.

use std::collections::HashMap;
use std::time::{Duration, Instant};

use axum::Json;
use axum::extract::{Path, State};
use hipuppy_db::auth as dbauth;
use jsonwebtoken::jwk::JwkSet;
use jsonwebtoken::{Algorithm, DecodingKey, Validation};
use serde::{Deserialize, Serialize};
use tokio::sync::RwLock;
use uuid::Uuid;

use super::{Authed, issue_session, put_ceremony, take_ceremony, unique_violation_to_conflict};
use crate::error::{ApiError, ApiResult};
use crate::state::AppState;
use crate::wire::{AccountBundle, OK, Ok, Platform, SessionOut};

const GOOGLE_JWKS: &str = "https://www.googleapis.com/oauth2/v3/certs";
const APPLE_JWKS: &str = "https://appleid.apple.com/auth/keys";
const JWKS_TTL: Duration = Duration::from_secs(60 * 60);

#[derive(Default)]
pub struct JwksCache(RwLock<HashMap<&'static str, (Instant, JwkSet)>>);

impl JwksCache {
    async fn get(&self, http: &reqwest::Client, url: &'static str, kid: &str) -> ApiResult<DecodingKey> {
        {
            let cache = self.0.read().await;
            if let Some((at, set)) = cache.get(url) {
                if at.elapsed() < JWKS_TTL {
                    if let Some(jwk) = set.find(kid) {
                        return DecodingKey::from_jwk(jwk).map_err(|e| ApiError::Internal(e.into()));
                    }
                }
            }
        }
        let set: JwkSet = http
            .get(url)
            .send()
            .await
            .and_then(|r| r.error_for_status())
            .map_err(|_| ApiError::Unavailable("provider_unavailable", "couldn't reach the sign-in provider"))?
            .json()
            .await
            .map_err(|_| ApiError::Unavailable("provider_unavailable", "couldn't reach the sign-in provider"))?;
        let key = set.find(kid).map(DecodingKey::from_jwk).transpose().map_err(|e| ApiError::Internal(e.into()))?;
        self.0.write().await.insert(url, (Instant::now(), set));
        key.ok_or(ApiError::Forbidden("bad_token", "that sign-in token isn't valid"))
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Provider {
    Google,
    Apple,
    Discord,
}

impl Provider {
    fn as_str(self) -> &'static str {
        match self {
            Provider::Google => "google",
            Provider::Apple => "apple",
            Provider::Discord => "discord",
        }
    }
}

#[derive(Deserialize)]
struct Claims {
    sub: String,
}

async fn verify_id_token(s: &AppState, provider: Provider, token: &str) -> ApiResult<String> {
    let bad = || ApiError::Forbidden("bad_token", "that sign-in token isn't valid");
    let (url, issuers, audiences): (&'static str, &[&str], &[String]) = match provider {
        Provider::Google => (GOOGLE_JWKS, &["accounts.google.com", "https://accounts.google.com"], &s.config.google_client_ids),
        Provider::Apple => (APPLE_JWKS, &["https://appleid.apple.com"], &s.config.apple_client_ids),
        Provider::Discord => return Err(bad()),
    };
    if audiences.is_empty() {
        return Err(ApiError::Unavailable("provider_disabled", "that sign-in method isn't set up on this server"));
    }
    let header = jsonwebtoken::decode_header(token).map_err(|_| bad())?;
    if header.alg != Algorithm::RS256 {
        return Err(bad());
    }
    let key = s.jwks.get(&s.http, url, &header.kid.ok_or_else(bad)?).await?;
    let mut v = Validation::new(Algorithm::RS256);
    v.set_issuer(issuers);
    v.set_audience(audiences);
    v.set_required_spec_claims(&["exp", "iss", "aud", "sub"]);
    v.leeway = 60;
    let data = jsonwebtoken::decode::<Claims>(token, &key, &v).map_err(|_| bad())?;
    Ok(data.claims.sub)
}

#[derive(Deserialize)]
struct DiscordToken {
    access_token: String,
}

#[derive(Deserialize)]
struct DiscordUser {
    id: String,
}

async fn discord_subject(s: &AppState, code: &str, verifier: &str, redirect_uri: &str) -> ApiResult<String> {
    let cfg = s
        .config
        .discord
        .as_ref()
        .ok_or(ApiError::Unavailable("provider_disabled", "that sign-in method isn't set up on this server"))?;
    let bad = || ApiError::Forbidden("bad_token", "Discord didn't accept that sign-in");
    let token: DiscordToken = s
        .http
        .post("https://discord.com/api/oauth2/token")
        .form(&[
            ("grant_type", "authorization_code"),
            ("code", code),
            ("redirect_uri", redirect_uri),
            ("code_verifier", verifier),
            ("client_id", &cfg.client_id),
            ("client_secret", &cfg.client_secret),
        ])
        .send()
        .await
        .map_err(|_| ApiError::Unavailable("provider_unavailable", "couldn't reach Discord"))?
        .error_for_status()
        .map_err(|_| bad())?
        .json()
        .await
        .map_err(|_| bad())?;
    let user: DiscordUser = s
        .http
        .get("https://discord.com/api/users/@me")
        .bearer_auth(&token.access_token)
        .send()
        .await
        .map_err(|_| ApiError::Unavailable("provider_unavailable", "couldn't reach Discord"))?
        .error_for_status()
        .map_err(|_| bad())?
        .json()
        .await
        .map_err(|_| bad())?;
    // We only wanted the id; let the token go.
    let _ = s
        .http
        .post("https://discord.com/api/oauth2/token/revoke")
        .form(&[("token", token.access_token.as_str()), ("client_id", &cfg.client_id), ("client_secret", &cfg.client_secret)])
        .send()
        .await;
    Ok(user.id)
}

#[derive(Deserialize)]
pub struct ProofIn {
    provider: Provider,
    #[serde(default)]
    id_token: Option<String>,
    #[serde(default)]
    code: Option<String>,
    #[serde(default)]
    code_verifier: Option<String>,
    #[serde(default)]
    redirect_uri: Option<String>,
}

async fn subject_index(s: &AppState, p: &ProofIn) -> ApiResult<Vec<u8>> {
    let sub = match (p.provider, &p.id_token, &p.code, &p.code_verifier, &p.redirect_uri) {
        (Provider::Google | Provider::Apple, Some(t), _, _, _) => verify_id_token(s, p.provider, t).await?,
        (Provider::Discord, _, Some(code), Some(v), Some(uri)) => discord_subject(s, code, v, uri).await?,
        _ => return Err(ApiError::bad("bad_oauth", "missing token for that provider")),
    };
    Ok(s.keys.oauth_index(p.provider.as_str(), &sub))
}

#[derive(Deserialize)]
pub struct SignInIn {
    #[serde(flatten)]
    proof: ProofIn,
    #[serde(default)]
    platform: Platform,
}

#[derive(Serialize)]
#[serde(tag = "status", rename_all = "snake_case")]
pub enum SignInOut {
    SignedIn { session: SessionOut },
    /// No account yet: finish with `/auth/oauth/signup` and this ceremony.
    NewAccount { ceremony: Uuid },
}

#[derive(Serialize, Deserialize)]
struct PendingSignup {
    provider: Provider,
    subject_index: crate::wire::B64,
}

pub async fn sign_in(State(s): State<AppState>, Json(r): Json<SignInIn>) -> ApiResult<Json<SignInOut>> {
    let index = subject_index(&s, &r.proof).await?;
    let mut tx = s.tx().await?;
    let out = match dbauth::account_by_oauth(&mut tx, r.proof.provider.as_str(), &index).await? {
        Some(account) => SignInOut::SignedIn { session: issue_session(&mut tx, account, r.platform).await? },
        None => SignInOut::NewAccount {
            ceremony: put_ceremony(&mut tx, "oauth_signup", &PendingSignup { provider: r.proof.provider, subject_index: index.into() })
                .await?,
        },
    };
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    Ok(Json(out))
}

#[derive(Deserialize)]
pub struct SignupIn {
    ceremony: Uuid,
    account: AccountBundle,
}

pub async fn signup(State(s): State<AppState>, Json(r): Json<SignupIn>) -> ApiResult<Json<SessionOut>> {
    let mut tx = s.tx().await?;
    let st: PendingSignup = take_ceremony(&mut tx, r.ceremony, "oauth_signup").await?;
    let id = Uuid::now_v7();
    super::create_account(&mut tx, &s, id, &r.account, None).await?;
    dbauth::link_oauth(&mut tx, id, st.provider.as_str(), &st.subject_index)
        .await
        .map_err(|e| unique_violation_to_conflict(e, "already_linked", "that account is already linked to someone"))?;
    let out = issue_session(&mut tx, id, r.account.platform).await?;
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    Ok(Json(out))
}

/// Links another provider to the signed-in account.
pub async fn link(State(s): State<AppState>, a: Authed, Json(p): Json<ProofIn>) -> ApiResult<Json<Ok>> {
    let index = subject_index(&s, &p).await?;
    let mut c = s.conn().await?;
    dbauth::link_oauth(&mut c, a.account, p.provider.as_str(), &index)
        .await
        .map_err(|e| unique_violation_to_conflict(e, "already_linked", "that account is already linked"))?;
    Ok(Json(OK))
}

pub async fn unlink(State(s): State<AppState>, a: Authed, Path(provider): Path<Provider>) -> ApiResult<Json<Ok>> {
    let mut tx = s.tx().await?;
    if dbauth::login_method_count(&mut tx, a.account).await? <= 1 {
        return Err(ApiError::Conflict("last_login_method", "that's your only way to sign in"));
    }
    dbauth::unlink_oauth(&mut tx, a.account, provider.as_str()).await?;
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    Ok(Json(OK))
}
