//! Contexts: listing, the shared meta, limits, pause/resume, leaving, and
//! aftercare check-ins.

use axum::Json;
use axum::extract::{Path, Query, State};
use hipuppy_crypto::context::SealedContextKey;
use hipuppy_crypto::keys::PublicIdentity;
use hipuppy_db::{PgConnection, accounts, contexts as dbctx, items as dbitems, ledger as dbledger};
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use super::requests::{check_new_id, check_tz};
use crate::auth::Authed;
use crate::error::{ApiError, ApiResult};
use crate::state::AppState;
use crate::wire::{B64, OK, Ok, check_sealed};

/// What the caller needs to be allowed to do something in a context.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Need {
    Member,
    Dom,
    Sub,
}

/// Loads a context the caller belongs to, checking their role. Non-members
/// get a 404, not a 403, so context ids don't leak. In a solo context the
/// owner is both dom and sub.
pub async fn load(c: &mut PgConnection, account: Uuid, id: Uuid, need: Need, lock: bool) -> ApiResult<dbctx::ContextRow> {
    let ctx = if lock { dbctx::lock_context(c, id).await? } else { dbctx::get_context(c, id).await? }.ok_or(ApiError::NotFound)?;
    if !ctx.is_member(account) {
        return Err(ApiError::NotFound);
    }
    match need {
        Need::Member => {}
        Need::Dom if ctx.dom_id != account => return Err(ApiError::Forbidden("dom_only", "only the dom can do that")),
        Need::Sub if ctx.sub_id != account => return Err(ApiError::Forbidden("sub_only", "only the sub can do that")),
        _ => {}
    }
    Ok(ctx)
}

/// Fails unless the context is active (paused contexts are frozen).
pub fn require_active(ctx: &dbctx::ContextRow) -> ApiResult<()> {
    match ctx.status.as_str() {
        "active" => Ok(()),
        "paused" => Err(ApiError::Conflict("paused", "this context is paused")),
        _ => Err(ApiError::Conflict("ended", "this context has ended")),
    }
}

#[derive(Serialize)]
pub struct PartnerOut {
    account_id: Uuid,
    username: Option<String>,
    public_identity: PublicIdentity,
}

#[derive(Serialize)]
pub struct ContextOut {
    id: Uuid,
    /// `dom`, `sub` or `solo`, from the caller's point of view.
    role: &'static str,
    dom_id: Uuid,
    sub_id: Uuid,
    /// `None` for solo contexts.
    partner: Option<PartnerOut>,
    status: String,
    tz: String,
    balance: i64,
    created_at: jiff::Timestamp,
    paused_at: Option<jiff::Timestamp>,
    /// The context key sealed to the caller, and who sealed it (verify the
    /// signature against that member's identity before trusting it).
    sealed_key: Option<SealedContextKey>,
    key_sealer_id: Uuid,
    sealed_meta: Option<B64>,
    meta_version: i32,
    sealed_limits: Option<B64>,
    limits_version: i32,
    limits_ack_version: i32,
}

pub async fn context_out(c: &mut PgConnection, me: Uuid, x: dbctx::ContextRow) -> ApiResult<ContextOut> {
    let partner = if x.is_solo() {
        None
    } else {
        let pid = x.partner_of(me);
        let p = accounts::get(c, pid).await?.ok_or(ApiError::NotFound)?;
        Some(PartnerOut {
            account_id: pid,
            username: accounts::username_of(c, pid).await?,
            public_identity: PublicIdentity { sign: p.sign_pk, enc: p.enc_pk, binding: p.enc_binding },
        })
    };
    let sealed_key = dbctx::context_key(c, x.id, me)
        .await?
        .map(serde_json::from_value)
        .transpose()
        .map_err(|e| ApiError::Internal(e.into()))?;
    Ok(ContextOut {
        id: x.id,
        role: if x.is_solo() {
            "solo"
        } else if x.dom_id == me {
            "dom"
        } else {
            "sub"
        },
        dom_id: x.dom_id,
        sub_id: x.sub_id,
        partner,
        status: x.status,
        tz: x.tz,
        balance: x.balance,
        created_at: x.created_at.to_jiff(),
        paused_at: x.paused_at.map(|t| t.to_jiff()),
        sealed_key,
        key_sealer_id: x.key_sealer_id,
        sealed_meta: x.sealed_meta.map(B64),
        meta_version: x.meta_version,
        sealed_limits: x.sealed_limits.map(B64),
        limits_version: x.limits_version,
        limits_ack_version: x.limits_ack_version,
    })
}

pub async fn list(State(s): State<AppState>, a: Authed) -> ApiResult<Json<Vec<ContextOut>>> {
    let mut c = s.conn().await?;
    let mut out = Vec::new();
    for x in dbctx::contexts_of(&mut c, a.account).await? {
        out.push(context_out(&mut c, a.account, x).await?);
    }
    Ok(Json(out))
}

pub async fn get_one(State(s): State<AppState>, a: Authed, Path(id): Path<Uuid>) -> ApiResult<Json<ContextOut>> {
    let mut c = s.conn().await?;
    let x = load(&mut c, a.account, id, Need::Member, false).await?;
    Ok(Json(context_out(&mut c, a.account, x).await?))
}

#[derive(Deserialize)]
pub struct SoloIn {
    id: Uuid,
    tz: String,
    key: SealedContextKey,
}

/// A context with yourself: hi puppy! as a habit tracker.
pub async fn create_solo(State(s): State<AppState>, a: Authed, Json(r): Json<SoloIn>) -> ApiResult<Json<ContextOut>> {
    check_tz(&r.tz)?;
    check_new_id(r.id)?;
    let mut tx = s.tx().await?;
    dbctx::create_context(&mut tx, dbctx::NewContext { id: r.id, dom_id: a.account, sub_id: a.account, key_sealer_id: a.account, tz: &r.tz })
        .await
        .map_err(|e| crate::auth::unique_violation_to_conflict(e, "context_exists", "you already have a solo context"))?;
    dbctx::put_context_key(&mut tx, r.id, a.account, &serde_json::to_value(&r.key).map_err(anyhow::Error::from)?).await?;
    let x = dbctx::get_context(&mut tx, r.id).await?.ok_or(ApiError::NotFound)?;
    let o = context_out(&mut tx, a.account, x).await?;
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    Ok(Json(o))
}

#[derive(Deserialize)]
pub struct VersionedIn {
    sealed: B64,
    base_version: i32,
}

#[derive(Serialize)]
pub struct VersionOut {
    version: i32,
}

/// Either member can edit the shared meta; edits are optimistic so two
/// people editing at once don't silently overwrite each other.
pub async fn set_meta(State(s): State<AppState>, a: Authed, Path(id): Path<Uuid>, Json(r): Json<VersionedIn>) -> ApiResult<Json<VersionOut>> {
    check_sealed(&r.sealed)?;
    let mut c = s.conn().await?;
    let x = load(&mut c, a.account, id, Need::Member, false).await?;
    let v = dbctx::set_meta(&mut c, id, &r.sealed, r.base_version)
        .await?
        .ok_or(ApiError::Conflict("stale", "someone else changed this first; reload and try again"))?;
    s.poke_partner(&x, a.account);
    Ok(Json(VersionOut { version: v }))
}

#[derive(Deserialize)]
pub struct TzIn {
    tz: String,
}

pub async fn set_tz(State(s): State<AppState>, a: Authed, Path(id): Path<Uuid>, Json(r): Json<TzIn>) -> ApiResult<Json<Ok>> {
    check_tz(&r.tz)?;
    let mut c = s.conn().await?;
    load(&mut c, a.account, id, Need::Dom, false).await?;
    dbctx::set_tz(&mut c, id, &r.tz).await?;
    Ok(Json(OK))
}

/// The sub's limits: only the sub writes them.
pub async fn set_limits(State(s): State<AppState>, a: Authed, Path(id): Path<Uuid>, Json(r): Json<VersionedIn>) -> ApiResult<Json<VersionOut>> {
    check_sealed(&r.sealed)?;
    let mut c = s.conn().await?;
    let x = load(&mut c, a.account, id, Need::Sub, false).await?;
    let v = dbctx::set_limits(&mut c, id, &r.sealed, r.base_version)
        .await?
        .ok_or(ApiError::Conflict("stale", "your limits changed elsewhere; reload and try again"))?;
    s.poke_partner(&x, a.account);
    Ok(Json(VersionOut { version: v }))
}

#[derive(Deserialize)]
pub struct AckIn {
    version: i32,
}

/// The dom acknowledges having read a specific revision of the limits.
pub async fn ack_limits(State(s): State<AppState>, a: Authed, Path(id): Path<Uuid>, Json(r): Json<AckIn>) -> ApiResult<Json<Ok>> {
    let mut c = s.conn().await?;
    load(&mut c, a.account, id, Need::Dom, false).await?;
    if !dbctx::ack_limits(&mut c, id, r.version).await? {
        return Err(ApiError::Conflict("stale", "the limits changed since you read them"));
    }
    Ok(Json(OK))
}

/// Either member can pause at any time, no questions asked. While paused,
/// nothing can be claimed or spent, and no period is judged.
pub async fn pause(State(s): State<AppState>, a: Authed, Path(id): Path<Uuid>) -> ApiResult<Json<Ok>> {
    let mut c = s.conn().await?;
    let x = load(&mut c, a.account, id, Need::Member, false).await?;
    dbctx::set_status(&mut c, id, "paused").await?;
    s.poke_partner(&x, a.account);
    Ok(Json(OK))
}

pub async fn resume(State(s): State<AppState>, a: Authed, Path(id): Path<Uuid>) -> ApiResult<Json<Ok>> {
    let mut c = s.conn().await?;
    let x = load(&mut c, a.account, id, Need::Member, false).await?;
    dbctx::set_status(&mut c, id, "active").await?;
    s.poke_partner(&x, a.account);
    Ok(Json(OK))
}

/// Either member can leave, at any time; the context and everything in it is
/// deleted for both, and the partner gets a notice.
pub async fn leave(State(s): State<AppState>, a: Authed, Path(id): Path<Uuid>) -> ApiResult<Json<Ok>> {
    let mut tx = s.tx().await?;
    let x = load(&mut tx, a.account, id, Need::Member, true).await?;
    let partner = (!x.is_solo()).then(|| x.partner_of(a.account));
    dbctx::delete_context(&mut tx, id, partner).await?;
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    s.poke(partner);
    Ok(Json(OK))
}

#[derive(Deserialize)]
pub struct CheckInIn {
    id: Uuid,
    sealed_body: B64,
}

#[derive(Serialize)]
pub struct CheckInOut {
    id: Uuid,
    account_id: Uuid,
    sealed_body: B64,
    created_at: jiff::Timestamp,
}

pub async fn add_checkin(State(s): State<AppState>, a: Authed, Path(id): Path<Uuid>, Json(r): Json<CheckInIn>) -> ApiResult<Json<Ok>> {
    check_new_id(r.id)?;
    check_sealed(&r.sealed_body)?;
    let mut c = s.conn().await?;
    // Check-ins work even while paused: that's when they matter most.
    let x = load(&mut c, a.account, id, Need::Member, false).await?;
    dbctx::add_checkin(&mut c, r.id, id, a.account, &r.sealed_body)
        .await
        .map_err(|e| crate::auth::unique_violation_to_conflict(e, "duplicate", "already saved"))?;
    s.poke_partner(&x, a.account);
    Ok(Json(OK))
}

#[derive(Deserialize)]
pub struct Page {
    #[serde(default)]
    pub before: Option<jiff::Timestamp>,
    #[serde(default)]
    pub limit: Option<i64>,
}

impl Page {
    pub fn limit(&self) -> i64 {
        self.limit.unwrap_or(50).clamp(1, 200)
    }
    pub fn before(&self) -> Option<hipuppy_db::Ts> {
        self.before.map(hipuppy_db::ts)
    }
}

pub async fn checkins(State(s): State<AppState>, a: Authed, Path(id): Path<Uuid>, Query(p): Query<Page>) -> ApiResult<Json<Vec<CheckInOut>>> {
    let mut c = s.conn().await?;
    load(&mut c, a.account, id, Need::Member, false).await?;
    Ok(Json(
        dbctx::checkins(&mut c, id, p.limit())
            .await?
            .into_iter()
            .map(|r| CheckInOut { id: r.id, account_id: r.account_id, sealed_body: B64(r.sealed_body), created_at: r.created_at.to_jiff() })
            .collect(),
    ))
}

/// Everything in one context, for the data export.
pub async fn export_context(c: &mut PgConnection, me: Uuid, x: &dbctx::ContextRow) -> ApiResult<serde_json::Value> {
    let id = x.id;
    let ctx = context_out(c, me, x.clone()).await?;
    let actions = super::items::actions_out(c, x).await?;
    let completions = dbitems::completions(c, id, None, None, i64::MAX).await?;
    let rewards = dbitems::rewards(c, id).await?;
    let redemptions = dbitems::redemptions(c, id, None, i64::MAX).await?;
    let ledger = dbledger::entries(c, id, None, i64::MAX).await?;
    let checkins = dbctx::checkins(c, id, i64::MAX).await?;
    Ok(serde_json::json!({
        "context": ctx,
        "actions": actions,
        "completions": completions.into_iter().map(super::items::completion_out).collect::<Vec<_>>(),
        "rewards": rewards.into_iter().map(super::items::reward_out).collect::<Vec<_>>(),
        "redemptions": redemptions.into_iter().map(super::items::redemption_out).collect::<Vec<_>>(),
        "ledger": ledger.into_iter().map(super::items::ledger_out).collect::<Vec<_>>(),
        "checkins": checkins.into_iter().map(|r| CheckInOut { id: r.id, account_id: r.account_id, sealed_body: B64(r.sealed_body), created_at: r.created_at.to_jiff() }).collect::<Vec<_>>(),
    }))
}

