//! The admin API, behind id.loveh.art (passkey-only OIDC).
//!
//! `GET /admin/api/login` redirects to the identity provider;
//! `/admin/api/callback` checks the result, makes sure the person is on the
//! `HIPUPPY_ADMIN_SUBS` list, and sets a short-lived, HttpOnly, SameSite=Strict
//! cookie. Mutating calls also need an `x-admin: 1` header, which a cross-site
//! form can't send.
//!
//! Admins see counts, reports and an audit log. They can't read anyone's
//! content: report evidence is sealed to the moderation key, which only the
//! admin's browser holds.

use axum::Json;
use axum::Router;
use axum::extract::{FromRequestParts, Path, Query, State};
use axum::http::request::Parts;

use axum::response::Redirect;
use axum::routing::{get, post};
use axum_extra::extract::CookieJar;
use axum_extra::extract::cookie::{Cookie, SameSite};
use hipuppy_db::safety;
use openidconnect::core::{CoreAuthenticationFlow, CoreClient, CoreProviderMetadata};
use openidconnect::{
    AuthorizationCode, ClientId, ClientSecret, CsrfToken, IssuerUrl, Nonce, PkceCodeChallenge, PkceCodeVerifier, RedirectUrl,
    Scope, TokenResponse,
};
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::auth::{random_token, token_hash};
use crate::error::{ApiError, ApiResult};
use crate::state::AppState;
use crate::wire::{B64, OK, Ok};

const COOKIE: &str = "hipuppy_admin";
const SESSION_HOURS: i64 = 8;

pub fn router(state: AppState) -> Router {
    Router::new()
        .route("/api/login", get(login))
        .route("/api/callback", get(callback))
        .route("/api/logout", post(logout))
        .route("/api/me", get(me))
        .route("/api/stats", get(stats))
        .route("/api/reports", get(reports))
        .route("/api/reports/{id}/resolve", post(resolve))
        .route("/api/accounts/{id}/ban", post(ban))
        .route("/api/audit", get(audit))
        .layer(crate::body_limit(64 * 1024))
        .with_state(state)
}

fn disabled() -> ApiError {
    ApiError::Unavailable("admin_disabled", "the admin panel isn't configured on this server")
}

fn redirect_url(s: &AppState) -> ApiResult<RedirectUrl> {
    let u = s.config.public_url.join("/admin/api/callback").map_err(|e| ApiError::Internal(e.into()))?;
    RedirectUrl::new(u.to_string()).map_err(|e| ApiError::Internal(e.into()))
}

fn http() -> ApiResult<openidconnect::reqwest::Client> {
    openidconnect::reqwest::ClientBuilder::new()
        .redirect(openidconnect::reqwest::redirect::Policy::none())
        .timeout(std::time::Duration::from_secs(10))
        .build()
        .map_err(|e| ApiError::Internal(e.into()))
}

async fn metadata(s: &AppState, http: &openidconnect::reqwest::Client) -> ApiResult<CoreProviderMetadata> {
    let cfg = s.config.admin.as_ref().ok_or_else(disabled)?;
    let issuer = IssuerUrl::new(cfg.issuer.to_string().trim_end_matches('/').to_owned()).map_err(|e| ApiError::Internal(e.into()))?;
    CoreProviderMetadata::discover_async(issuer, http)
        .await
        .map_err(|e| {
            tracing::error!(error = ?e, "OIDC discovery failed");
            ApiError::Unavailable("idp_unavailable", "couldn't reach the identity provider")
        })
}

#[derive(Serialize, Deserialize)]
struct Pending {
    nonce: String,
    verifier: String,
}

async fn login(State(s): State<AppState>) -> ApiResult<Redirect> {
    let cfg = s.config.admin.as_ref().ok_or_else(disabled)?;
    let http = http()?;
    let client = CoreClient::from_provider_metadata(metadata(&s, &http).await?, ClientId::new(cfg.client_id.clone()), Some(ClientSecret::new(cfg.client_secret.clone())))
        .set_redirect_uri(redirect_url(&s)?);
    let (challenge, verifier) = PkceCodeChallenge::new_random_sha256();
    let mut c = s.conn().await?;
    let nonce = Nonce::new_random();
    let id = crate::auth::put_ceremony(&mut c, "admin_oidc", &Pending { nonce: nonce.secret().clone(), verifier: verifier.secret().clone() }).await?;
    let (url, _, _) = client
        .authorize_url(CoreAuthenticationFlow::AuthorizationCode, move || CsrfToken::new(id.to_string()), move || nonce.clone())
        .add_scope(Scope::new("openid".into()))
        .add_scope(Scope::new("profile".into()))
        .set_pkce_challenge(challenge)
        .url();
    Ok(Redirect::to(url.as_str()))
}

#[derive(Deserialize)]
struct CallbackQuery {
    code: String,
    state: Uuid,
}

async fn callback(State(s): State<AppState>, jar: CookieJar, Query(q): Query<CallbackQuery>) -> ApiResult<(CookieJar, Redirect)> {
    let cfg = s.config.admin.as_ref().ok_or_else(disabled)?;
    let mut c = s.conn().await?;
    let pending: Pending = crate::auth::take_ceremony(&mut c, q.state, "admin_oidc").await?;
    let http = http()?;
    let client = CoreClient::from_provider_metadata(metadata(&s, &http).await?, ClientId::new(cfg.client_id.clone()), Some(ClientSecret::new(cfg.client_secret.clone())))
        .set_redirect_uri(redirect_url(&s)?);
    let denied = || ApiError::Forbidden("admin_denied", "you're not an admin here");
    let token = client
        .exchange_code(AuthorizationCode::new(q.code))
        .map_err(|e| ApiError::Internal(e.into()))?
        .set_pkce_verifier(PkceCodeVerifier::new(pending.verifier))
        .request_async(&http)
        .await
        .map_err(|e| {
            tracing::warn!(error = ?e, "admin token exchange failed");
            denied()
        })?;
    let id_token = token.id_token().ok_or_else(denied)?;
    let claims = id_token.claims(&client.id_token_verifier(), &Nonce::new(pending.nonce)).map_err(|e| {
        tracing::warn!(error = ?e, "admin id token rejected");
        denied()
    })?;
    let sub = claims.subject().as_str().to_owned();
    if !cfg.allowed_subs.iter().any(|a| a == &sub) {
        tracing::warn!(%sub, "non-admin tried to sign in to the admin panel");
        return Err(denied());
    }
    let name = claims.preferred_username().map(|u| u.as_str().to_owned());
    let token = random_token();
    hipuppy_db::sqlx::query(
        "INSERT INTO admin_sessions (token_hash, admin_sub, admin_name, expires_at) VALUES ($1, $2, $3, now() + make_interval(hours => $4))",
    )
    .bind(token_hash(&token))
    .bind(&sub)
    .bind(&name)
    .bind(SESSION_HOURS as i32)
    .execute(&mut *c)
    .await
    .map_err(hipuppy_db::DbError::from)?;
    safety::audit(&mut c, &sub, "sign_in", None, None).await?;
    let secure = s.config.public_url.scheme() == "https";
    let cookie = Cookie::build((COOKIE, token))
        .http_only(true)
        .secure(secure)
        .same_site(SameSite::Strict)
        .path("/admin/api")
        .build();
    let dest = s.config.web_origin.join("/admin").map(|u| u.to_string()).unwrap_or_else(|_| "/admin".into());
    Ok((jar.add(cookie), Redirect::to(&dest)))
}

/// A signed-in admin.
pub struct Admin {
    pub sub: String,
    pub name: Option<String>,
}

impl FromRequestParts<AppState> for Admin {
    type Rejection = ApiError;

    async fn from_request_parts(parts: &mut Parts, s: &AppState) -> Result<Self, Self::Rejection> {
        let cfg = s.config.admin.as_ref().ok_or_else(disabled)?;
        let jar = CookieJar::from_headers(&parts.headers);
        let token = jar.get(COOKIE).map(|c| c.value().to_owned()).ok_or(ApiError::Unauthorized)?;
        if parts.method != axum::http::Method::GET && parts.headers.get("x-admin").and_then(|v| v.to_str().ok()) != Some("1") {
            return Err(ApiError::Forbidden("csrf", "missing x-admin header"));
        }
        let mut c = s.conn().await?;
        let row: Option<(String, Option<String>)> =
            hipuppy_db::sqlx::query_as("SELECT admin_sub, admin_name FROM admin_sessions WHERE token_hash = $1 AND expires_at > now()")
                .bind(token_hash(&token))
                .fetch_optional(&mut *c)
                .await
                .map_err(hipuppy_db::DbError::from)?;
        let (sub, name) = row.ok_or(ApiError::Unauthorized)?;
        // Removing someone from the allow-list locks them out immediately.
        if !cfg.allowed_subs.iter().any(|a| a == &sub) {
            return Err(ApiError::Unauthorized);
        }
        Ok(Admin { sub, name })
    }
}

async fn logout(State(s): State<AppState>, jar: CookieJar, _a: Admin) -> ApiResult<(CookieJar, Json<Ok>)> {
    if let Some(t) = jar.get(COOKIE) {
        let mut c = s.conn().await?;
        hipuppy_db::sqlx::query("DELETE FROM admin_sessions WHERE token_hash = $1")
            .bind(token_hash(t.value()))
            .execute(&mut *c)
            .await
            .map_err(hipuppy_db::DbError::from)?;
    }
    Ok((jar.remove(Cookie::build(COOKIE).path("/admin/api")), Json(OK)))
}

#[derive(Serialize)]
struct MeOut {
    sub: String,
    name: Option<String>,
    moderation_key: Option<String>,
}

async fn me(State(s): State<AppState>, a: Admin) -> Json<MeOut> {
    Json(MeOut { sub: a.sub, name: a.name, moderation_key: s.config.moderation_key.clone() })
}

async fn stats(State(s): State<AppState>, _a: Admin) -> ApiResult<Json<safety::Stats>> {
    let mut c = s.conn().await?;
    Ok(Json(safety::stats(&mut c).await?))
}

#[derive(Deserialize)]
struct ReportsQuery {
    #[serde(default)]
    status: Option<String>,
}

#[derive(Serialize)]
struct ReportOut {
    id: Uuid,
    reported_id: Option<Uuid>,
    reported_username: Option<String>,
    reported_banned: bool,
    category: String,
    sealed_evidence: Option<B64>,
    status: String,
    created_at: jiff::Timestamp,
    resolved_at: Option<jiff::Timestamp>,
    resolved_by: Option<String>,
}

async fn reports(State(s): State<AppState>, _a: Admin, Query(q): Query<ReportsQuery>) -> ApiResult<Json<Vec<ReportOut>>> {
    let mut c = s.conn().await?;
    let status = q.status.filter(|v| v != "all").or(Some("open".into()));
    let status = if status.as_deref() == Some("any") { None } else { status };
    Ok(Json(
        safety::reports(&mut c, status.as_deref(), 200)
            .await?
            .into_iter()
            .map(|r| ReportOut {
                id: r.id,
                reported_id: r.reported_id,
                reported_username: r.reported_username,
                reported_banned: r.reported_banned.unwrap_or(false),
                category: r.category,
                sealed_evidence: r.sealed_evidence.map(B64),
                status: r.status,
                created_at: r.created_at.to_jiff(),
                resolved_at: r.resolved_at.map(|t| t.to_jiff()),
                resolved_by: r.resolved_by,
            })
            .collect(),
    ))
}

#[derive(Deserialize)]
struct ResolveIn {
    /// `actioned` or `dismissed`.
    status: String,
    #[serde(default)]
    ban: bool,
}

async fn resolve(State(s): State<AppState>, a: Admin, Path(id): Path<Uuid>, Json(r): Json<ResolveIn>) -> ApiResult<Json<Ok>> {
    if !matches!(r.status.as_str(), "actioned" | "dismissed") {
        return Err(ApiError::bad("bad_status", "status is actioned or dismissed"));
    }
    let mut tx = s.tx().await?;
    let reported = safety::resolve_report(&mut tx, id, &r.status, &a.sub).await?.ok_or(ApiError::NotFound)?;
    if r.ban {
        let target = reported.ok_or(ApiError::bad("no_target", "that report doesn't name an account"))?;
        hipuppy_db::accounts::set_banned(&mut tx, target, true).await?;
        safety::audit(&mut tx, &a.sub, "ban", Some(&target.to_string()), Some(&serde_json::json!({"report": id}))).await?;
    }
    safety::audit(&mut tx, &a.sub, "resolve_report", Some(&id.to_string()), Some(&serde_json::json!({"status": r.status}))).await?;
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    Ok(Json(OK))
}

#[derive(Deserialize)]
struct BanIn {
    banned: bool,
}

async fn ban(State(s): State<AppState>, a: Admin, Path(id): Path<Uuid>, Json(r): Json<BanIn>) -> ApiResult<Json<Ok>> {
    let mut tx = s.tx().await?;
    if !hipuppy_db::accounts::set_banned(&mut tx, id, r.banned).await? {
        return Err(ApiError::NotFound);
    }
    safety::audit(&mut tx, &a.sub, if r.banned { "ban" } else { "unban" }, Some(&id.to_string()), None).await?;
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    Ok(Json(OK))
}

#[derive(Serialize)]
struct AuditOut {
    id: Uuid,
    admin_sub: String,
    action: String,
    target: Option<String>,
    details: Option<serde_json::Value>,
    created_at: jiff::Timestamp,
}

async fn audit(State(s): State<AppState>, _a: Admin) -> ApiResult<Json<Vec<AuditOut>>> {
    let mut c = s.conn().await?;
    Ok(Json(
        safety::audit_log(&mut c, 500)
            .await?
            .into_iter()
            .map(|r| AuditOut { id: r.id, admin_sub: r.admin_sub, action: r.action, target: r.target, details: r.details, created_at: r.created_at.to_jiff() })
            .collect(),
    ))
}

