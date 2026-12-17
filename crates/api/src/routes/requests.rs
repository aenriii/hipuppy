//! Requests to start a context. Jane asks John "can I be your dom?" (or
//! "your sub?"); if John accepts, his app makes the context key, seals it to
//! both of them, and the context exists.

use axum::Json;
use axum::extract::{Path, State};
use hipuppy_crypto::context::SealedContextKey;
use hipuppy_db::{accounts, contexts as dbctx};
use hipuppy_model::{Role, Username};
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use super::contexts::{ContextOut, context_out};
use crate::auth::Authed;
use crate::error::{ApiError, ApiResult};
use crate::state::AppState;
use crate::wire::{B64, OK, Ok, check_sealed_opt};

pub const MAX_PENDING_OUTGOING: i64 = 25;

#[derive(Serialize)]
pub struct RequestOut {
    id: Uuid,
    /// `incoming` or `outgoing`, from the caller's point of view.
    direction: &'static str,
    from_account: Uuid,
    from_username: Option<String>,
    to_account: Uuid,
    to_username: Option<String>,
    /// The role the sender wants.
    from_role: String,
    status: String,
    sealed_body: Option<B64>,
    created_at: jiff::Timestamp,
}

fn out(me: Uuid, r: dbctx::RequestRow) -> RequestOut {
    RequestOut {
        id: r.id,
        direction: if r.from_id == me { "outgoing" } else { "incoming" },
        from_account: r.from_id,
        from_username: r.from_username,
        to_account: r.to_id,
        to_username: r.to_username,
        from_role: r.from_role,
        status: r.status,
        sealed_body: r.sealed_body.map(B64),
        created_at: r.created_at.to_jiff(),
    }
}

pub async fn list(State(s): State<AppState>, a: Authed) -> ApiResult<Json<Vec<RequestOut>>> {
    let mut c = s.conn().await?;
    Ok(Json(dbctx::pending_requests(&mut c, a.account).await?.into_iter().map(|r| out(a.account, r)).collect()))
}

#[derive(Deserialize)]
pub struct CreateIn {
    to_username: String,
    /// The role *you* want in the context.
    role: Role,
    /// Optional message, sealed to the recipient's identity
    /// (`sealed_box` purpose `"request"`).
    #[serde(default)]
    sealed_body: Option<B64>,
}

pub async fn create(State(s): State<AppState>, a: Authed, Json(r): Json<CreateIn>) -> ApiResult<Json<RequestOut>> {
    check_sealed_opt(&r.sealed_body)?;
    let mut tx = s.tx().await?;
    let to = Username::parse(&r.to_username).map_err(|_| ApiError::NotFound)?;
    let target = accounts::by_username(&mut tx, to.as_str()).await?.ok_or(ApiError::NotFound)?;
    if target.id == a.account {
        return Err(ApiError::bad("self", "to train yourself, start a solo context"));
    }
    if accounts::blocked_between(&mut tx, a.account, target.id).await? {
        return Err(ApiError::NotFound);
    }
    let (dom, sub) = match r.role {
        Role::Dom => (a.account, target.id),
        Role::Sub => (target.id, a.account),
    };
    if dbctx::context_exists_between(&mut tx, dom, sub).await? {
        return Err(ApiError::Conflict("context_exists", "you two already have that context"));
    }
    if dbctx::pending_outgoing_count(&mut tx, a.account).await? >= MAX_PENDING_OUTGOING {
        return Err(ApiError::TooMany);
    }
    let id = Uuid::now_v7();
    dbctx::create_request(&mut tx, id, a.account, target.id, r.role.as_str(), r.sealed_body.as_deref())
        .await
        .map_err(|e| crate::auth::unique_violation_to_conflict(e, "request_exists", "you already asked them that"))?;
    let row = dbctx::get_request(&mut tx, id).await?.ok_or(ApiError::NotFound)?;
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    s.poke([target.id]);
    Ok(Json(out(a.account, row)))
}

#[derive(Deserialize)]
pub struct AcceptIn {
    /// Chosen by the accepting client: the id is bound into the key sealing.
    context_id: Uuid,
    /// IANA time zone the context's days and weeks are counted in.
    tz: String,
    /// The context key sealed to the accepter (you) and to the requester.
    key_for_me: SealedContextKey,
    key_for_them: SealedContextKey,
}

pub fn check_tz(tz: &str) -> ApiResult<()> {
    jiff::tz::TimeZone::get(tz).map(|_| ()).map_err(|_| ApiError::bad("bad_tz", "unknown time zone"))
}

pub fn check_new_id(id: Uuid) -> ApiResult<()> {
    match id.get_version_num() {
        4 | 7 => Ok(()),
        _ => Err(ApiError::bad("bad_id", "ids must be UUIDv4 or v7")),
    }
}

fn sealed_json(k: &SealedContextKey) -> ApiResult<serde_json::Value> {
    if k.enc.len() > 64 || k.ct.len() > 128 || k.sig.len() > 128 {
        return Err(ApiError::bad("bad_key", "sealed key is malformed"));
    }
    serde_json::to_value(k).map_err(|e| ApiError::Internal(e.into()))
}

pub async fn accept(State(s): State<AppState>, a: Authed, Path(id): Path<Uuid>, Json(r): Json<AcceptIn>) -> ApiResult<Json<ContextOut>> {
    check_tz(&r.tz)?;
    check_new_id(r.context_id)?;
    let mut tx = s.tx().await?;
    let req = dbctx::get_request(&mut tx, id).await?.ok_or(ApiError::NotFound)?;
    if req.to_id != a.account {
        return Err(ApiError::NotFound);
    }
    if accounts::blocked_between(&mut tx, req.from_id, req.to_id).await? {
        return Err(ApiError::NotFound);
    }
    if !dbctx::resolve_request(&mut tx, id, "accepted").await? {
        return Err(ApiError::Conflict("not_pending", "that request was already answered"));
    }
    let (dom, sub) = if req.from_role == "dom" { (req.from_id, req.to_id) } else { (req.to_id, req.from_id) };
    dbctx::create_context(&mut tx, dbctx::NewContext { id: r.context_id, dom_id: dom, sub_id: sub, key_sealer_id: a.account, tz: &r.tz })
        .await
        .map_err(|e| crate::auth::unique_violation_to_conflict(e, "context_exists", "you two already have that context"))?;
    dbctx::put_context_key(&mut tx, r.context_id, a.account, &sealed_json(&r.key_for_me)?).await?;
    dbctx::put_context_key(&mut tx, r.context_id, req.from_id, &sealed_json(&r.key_for_them)?).await?;
    let ctx = dbctx::get_context(&mut tx, r.context_id).await?.ok_or(ApiError::NotFound)?;
    let o = context_out(&mut tx, a.account, ctx).await?;
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    s.poke([req.from_id]);
    Ok(Json(o))
}

pub async fn deny(State(s): State<AppState>, a: Authed, Path(id): Path<Uuid>) -> ApiResult<Json<Ok>> {
    let mut c = s.conn().await?;
    let req = dbctx::get_request(&mut c, id).await?.ok_or(ApiError::NotFound)?;
    if req.to_id != a.account {
        return Err(ApiError::NotFound);
    }
    dbctx::resolve_request(&mut c, id, "denied").await?;
    Ok(Json(OK))
}

pub async fn cancel(State(s): State<AppState>, a: Authed, Path(id): Path<Uuid>) -> ApiResult<Json<Ok>> {
    let mut c = s.conn().await?;
    let req = dbctx::get_request(&mut c, id).await?.ok_or(ApiError::NotFound)?;
    if req.from_id != a.account {
        return Err(ApiError::NotFound);
    }
    dbctx::resolve_request(&mut c, id, "cancelled").await?;
    Ok(Json(OK))
}
