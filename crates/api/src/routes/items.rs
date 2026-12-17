//! Actions, completions (claims), rewards, redemptions and the ledger.

use axum::Json;
use axum::extract::{Path, Query, State};
use hipuppy_db::{PgConnection, contexts as dbctx, items as db, ledger as dbledger};
use hipuppy_model::{ActionRule, LedgerReason, Marker, ProofRequirement, RewardRule, schedule};
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use super::contexts::{Need, Page, load, require_active};
use super::requests::check_new_id;
use crate::auth::Authed;
use crate::error::{ApiError, ApiResult};
use crate::state::AppState;
use crate::wire::{B64, OK, Ok, check_sealed, check_sealed_opt};

fn rule_of(v: &serde_json::Value) -> ApiResult<ActionRule> {
    serde_json::from_value(v.clone()).map_err(|e| ApiError::Internal(anyhow::anyhow!("stored rule: {e}")))
}

fn tz_of(x: &dbctx::ContextRow) -> ApiResult<jiff::tz::TimeZone> {
    jiff::tz::TimeZone::get(&x.tz).map_err(|e| ApiError::Internal(e.into()))
}

fn rule_err(e: hipuppy_model::RuleError) -> ApiError {
    ApiError::bad("bad_rule", e.to_string())
}

async fn commit(tx: hipuppy_db::Transaction<'static, hipuppy_db::Postgres>) -> ApiResult<()> {
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    Ok(())
}

fn dup(e: hipuppy_db::DbError) -> ApiError {
    crate::auth::unique_violation_to_conflict(e, "duplicate", "that id is already used")
}

// Actions -----------------------------------------------------------------------------

#[derive(Serialize)]
pub struct Progress {
    period_key: String,
    starts_at: Option<jiff::Timestamp>,
    ends_at: Option<jiff::Timestamp>,
    count: i64,
    /// Whether one more completion is allowed (cap not reached).
    can_complete: bool,
}

#[derive(Serialize)]
pub struct ActionOut {
    id: Uuid,
    rule: ActionRule,
    sealed_body: B64,
    active: bool,
    created_at: jiff::Timestamp,
    updated_at: jiff::Timestamp,
    current: Progress,
    streak: i64,
}

async fn action_out(c: &mut PgConnection, x: &dbctx::ContextRow, a: db::ActionRow) -> ApiResult<ActionOut> {
    let rule = rule_of(&a.rule)?;
    let tz = tz_of(x)?;
    let window = schedule::window_at(rule.period, &tz, jiff::Timestamp::now()).map_err(|e| ApiError::Internal(e.into()))?;
    let key = window.as_ref().map(|w| w.key.clone()).unwrap_or_else(schedule::PeriodKey::unscheduled);
    let count = db::count_in_period(c, a.id, &key.0).await?;
    Ok(ActionOut {
        id: a.id,
        current: Progress {
            period_key: key.0,
            starts_at: window.as_ref().map(|w| w.start),
            ends_at: window.as_ref().map(|w| w.end),
            count,
            can_complete: schedule::may_complete(&rule, count.try_into().unwrap_or(u32::MAX)),
        },
        streak: db::streak(c, a.id).await?,
        rule,
        sealed_body: B64(a.sealed_body),
        active: a.active,
        created_at: a.created_at.to_jiff(),
        updated_at: a.updated_at.to_jiff(),
    })
}

pub async fn actions_out(c: &mut PgConnection, x: &dbctx::ContextRow) -> ApiResult<Vec<ActionOut>> {
    let mut out = Vec::new();
    for a in db::actions(c, x.id).await? {
        out.push(action_out(c, x, a).await?);
    }
    Ok(out)
}

pub async fn list_actions(State(s): State<AppState>, au: Authed, Path(id): Path<Uuid>) -> ApiResult<Json<Vec<ActionOut>>> {
    let mut c = s.conn().await?;
    let x = load(&mut c, au.account, id, Need::Member, false).await?;
    Ok(Json(actions_out(&mut c, &x).await?))
}

pub const MAX_ACTIONS: usize = 200;
pub const MAX_REWARDS: usize = 200;

#[derive(Deserialize)]
pub struct ActionIn {
    id: Uuid,
    rule: ActionRule,
    sealed_body: B64,
}

pub async fn create_action(State(s): State<AppState>, au: Authed, Path(id): Path<Uuid>, Json(r): Json<ActionIn>) -> ApiResult<Json<ActionOut>> {
    check_new_id(r.id)?;
    check_sealed(&r.sealed_body)?;
    r.rule.validate().map_err(rule_err)?;
    let mut tx = s.tx().await?;
    let x = load(&mut tx, au.account, id, Need::Dom, true).await?;
    if db::actions(&mut tx, id).await?.len() >= MAX_ACTIONS {
        return Err(ApiError::Conflict("too_many", "that's a lot of actions already"));
    }
    let rule = serde_json::to_value(&r.rule).map_err(anyhow::Error::from)?;
    db::create_action(&mut tx, r.id, id, &rule, &r.sealed_body).await.map_err(dup)?;
    let a = db::get_action(&mut tx, id, r.id).await?.ok_or(ApiError::NotFound)?;
    let out = action_out(&mut tx, &x, a).await?;
    commit(tx).await?;
    s.poke_partner(&x, au.account);
    Ok(Json(out))
}

#[derive(Deserialize)]
pub struct ActionUpdate {
    #[serde(default)]
    rule: Option<ActionRule>,
    #[serde(default)]
    sealed_body: Option<B64>,
    #[serde(default)]
    active: Option<bool>,
}

pub async fn update_action(
    State(s): State<AppState>,
    au: Authed,
    Path((id, aid)): Path<(Uuid, Uuid)>,
    Json(r): Json<ActionUpdate>,
) -> ApiResult<Json<ActionOut>> {
    check_sealed_opt(&r.sealed_body)?;
    if let Some(rule) = &r.rule {
        rule.validate().map_err(rule_err)?;
    }
    let mut tx = s.tx().await?;
    let x = load(&mut tx, au.account, id, Need::Dom, true).await?;
    let rule = r.rule.as_ref().map(serde_json::to_value).transpose().map_err(anyhow::Error::from)?;
    if !db::update_action(&mut tx, id, aid, rule.as_ref(), r.sealed_body.as_deref(), r.active).await? {
        return Err(ApiError::NotFound);
    }
    let a = db::get_action(&mut tx, id, aid).await?.ok_or(ApiError::NotFound)?;
    let out = action_out(&mut tx, &x, a).await?;
    commit(tx).await?;
    Ok(Json(out))
}

pub async fn delete_action(State(s): State<AppState>, au: Authed, Path((id, aid)): Path<(Uuid, Uuid)>) -> ApiResult<Json<Ok>> {
    let mut c = s.conn().await?;
    load(&mut c, au.account, id, Need::Dom, false).await?;
    if !db::delete_action(&mut c, id, aid).await? {
        return Err(ApiError::NotFound);
    }
    Ok(Json(OK))
}

#[derive(Serialize)]
pub struct CloseOut {
    period_key: String,
    outcome: String,
    count: i32,
    delta: i32,
    closed_at: jiff::Timestamp,
}

/// Recent closed periods of one action (for streak dots and history).
pub async fn action_history(State(s): State<AppState>, au: Authed, Path((id, aid)): Path<(Uuid, Uuid)>) -> ApiResult<Json<Vec<CloseOut>>> {
    let mut c = s.conn().await?;
    load(&mut c, au.account, id, Need::Member, false).await?;
    db::get_action(&mut c, id, aid).await?.ok_or(ApiError::NotFound)?;
    Ok(Json(
        db::recent_closes(&mut c, aid, 60)
            .await?
            .into_iter()
            .map(|r| CloseOut { period_key: r.period_key, outcome: r.outcome, count: r.count, delta: r.delta, closed_at: r.closed_at.to_jiff() })
            .collect(),
    ))
}

// Completions -------------------------------------------------------------------------------

#[derive(Serialize)]
pub struct CompletionOut {
    id: Uuid,
    action_id: Uuid,
    period_key: String,
    marked_by: Option<Uuid>,
    points: i32,
    has_proof: bool,
    sealed_body: Option<B64>,
    created_at: jiff::Timestamp,
    voided_at: Option<jiff::Timestamp>,
    sealed_void_reason: Option<B64>,
}

pub fn completion_out(r: db::CompletionRow) -> CompletionOut {
    CompletionOut {
        id: r.id,
        action_id: r.action_id,
        period_key: r.period_key,
        marked_by: r.marked_by,
        points: r.points,
        has_proof: r.has_proof,
        sealed_body: r.sealed_body.map(B64),
        created_at: r.created_at.to_jiff(),
        voided_at: r.voided_at.map(|t| t.to_jiff()),
        sealed_void_reason: r.sealed_void_reason.map(B64),
    }
}

#[derive(Deserialize)]
pub struct CompletionsQuery {
    #[serde(default)]
    action: Option<Uuid>,
    // Not `#[serde(flatten)]`: flattening breaks number parsing in query strings.
    #[serde(default)]
    before: Option<jiff::Timestamp>,
    #[serde(default)]
    limit: Option<i64>,
}

impl CompletionsQuery {
    fn page(&self) -> Page {
        Page { before: self.before, limit: self.limit }
    }
}

pub async fn list_completions(
    State(s): State<AppState>,
    au: Authed,
    Path(id): Path<Uuid>,
    Query(q): Query<CompletionsQuery>,
) -> ApiResult<Json<Vec<CompletionOut>>> {
    let mut c = s.conn().await?;
    load(&mut c, au.account, id, Need::Member, false).await?;
    Ok(Json(
        db::completions(&mut c, id, q.action, q.page().before(), q.page().limit()).await?.into_iter().map(completion_out).collect(),
    ))
}

#[derive(Deserialize)]
pub struct CompleteIn {
    id: Uuid,
    action_id: Uuid,
    #[serde(default)]
    sealed_body: Option<B64>,
    /// The sealed body includes at least one proof image.
    #[serde(default)]
    has_proof: bool,
}

#[derive(Serialize)]
pub struct CompleteOut {
    completion: CompletionOut,
    balance: i64,
    period_count: i64,
}

/// "I did it!" Points land immediately; the period count goes up.
pub async fn complete(State(s): State<AppState>, au: Authed, Path(id): Path<Uuid>, Json(r): Json<CompleteIn>) -> ApiResult<Json<CompleteOut>> {
    check_new_id(r.id)?;
    check_sealed_opt(&r.sealed_body)?;
    let mut tx = s.tx().await?;
    let x = load(&mut tx, au.account, id, Need::Member, true).await?;
    require_active(&x)?;
    let action = db::get_action(&mut tx, id, r.action_id).await?.ok_or(ApiError::NotFound)?;
    if !action.active {
        return Err(ApiError::Conflict("inactive", "that action is switched off"));
    }
    let rule = rule_of(&action.rule)?;
    let allowed = x.is_solo()
        || match rule.marker {
            Marker::Sub => au.account == x.sub_id,
            Marker::Dom => au.account == x.dom_id,
            Marker::Either => true,
        };
    if !allowed {
        return Err(ApiError::Forbidden("not_your_mark", "the other side marks this one"));
    }
    if rule.proof == ProofRequirement::Required && !(r.has_proof && r.sealed_body.is_some()) {
        return Err(ApiError::bad("proof_required", "this one needs proof"));
    }
    let key = schedule::key_at(rule.period, &tz_of(&x)?, jiff::Timestamp::now()).map_err(|e| ApiError::Internal(e.into()))?;
    let count = db::count_in_period(&mut tx, action.id, &key.0).await?;
    if !schedule::may_complete(&rule, count.try_into().unwrap_or(u32::MAX)) {
        return Err(ApiError::Conflict("cap_reached", "that's the most for this period"));
    }
    db::create_completion(
        &mut tx,
        db::NewCompletion {
            id: r.id,
            context_id: id,
            action_id: action.id,
            period_key: &key.0,
            marked_by: au.account,
            points: rule.per_completion,
            has_proof: r.has_proof,
            sealed_body: r.sealed_body.as_deref(),
        },
    )
    .await
    .map_err(dup)?;
    let balance = if rule.per_completion != 0 {
        dbledger::append(
            &mut tx,
            dbledger::Entry {
                context_id: id,
                delta: rule.per_completion.into(),
                reason: LedgerReason::Completion.as_str(),
                ref_id: Some(r.id),
                sealed_note: None,
                idempotency_key: Some(&format!("completion:{}", r.id)),
            },
        )
        .await?
        .unwrap_or(x.balance)
    } else {
        x.balance
    };
    let row = db::get_completion(&mut tx, id, r.id).await?.ok_or(ApiError::NotFound)?;
    commit(tx).await?;
    s.poke_partner(&x, au.account);
    Ok(Json(CompleteOut { completion: completion_out(row), balance, period_count: count + 1 }))
}

#[derive(Deserialize)]
pub struct ReasonIn {
    #[serde(default)]
    sealed_reason: Option<B64>,
}

#[derive(Serialize)]
pub struct BalanceOut {
    balance: i64,
}

/// The dom says "that didn't count": the completion stops counting toward
/// its period and its points are reversed.
pub async fn void(State(s): State<AppState>, au: Authed, Path((id, cid)): Path<(Uuid, Uuid)>, Json(r): Json<ReasonIn>) -> ApiResult<Json<BalanceOut>> {
    check_sealed_opt(&r.sealed_reason)?;
    let mut tx = s.tx().await?;
    let x = load(&mut tx, au.account, id, Need::Dom, true).await?;
    let comp = db::get_completion(&mut tx, id, cid).await?.ok_or(ApiError::NotFound)?;
    if !db::void_completion(&mut tx, id, cid, r.sealed_reason.as_deref()).await? {
        return Err(ApiError::Conflict("already_voided", "that one was already voided"));
    }
    let balance = if comp.points != 0 {
        dbledger::append(
            &mut tx,
            dbledger::Entry {
                context_id: id,
                delta: -i64::from(comp.points),
                reason: LedgerReason::Void.as_str(),
                ref_id: Some(cid),
                sealed_note: r.sealed_reason.as_deref(),
                idempotency_key: Some(&format!("void:{cid}")),
            },
        )
        .await?
        .unwrap_or(x.balance)
    } else {
        x.balance
    };
    commit(tx).await?;
    s.poke_partner(&x, au.account);
    Ok(Json(BalanceOut { balance }))
}

// Rewards ------------------------------------------------------------------------------------

#[derive(Serialize)]
pub struct RewardOut {
    id: Uuid,
    cost: i64,
    max_claims: Option<i32>,
    claimed_count: i32,
    active: bool,
    sealed_body: B64,
    created_at: jiff::Timestamp,
    updated_at: jiff::Timestamp,
}

pub fn reward_out(r: db::RewardRow) -> RewardOut {
    RewardOut {
        id: r.id,
        cost: r.cost,
        max_claims: r.max_claims,
        claimed_count: r.claimed_count,
        active: r.active,
        sealed_body: B64(r.sealed_body),
        created_at: r.created_at.to_jiff(),
        updated_at: r.updated_at.to_jiff(),
    }
}

pub async fn list_rewards(State(s): State<AppState>, au: Authed, Path(id): Path<Uuid>) -> ApiResult<Json<Vec<RewardOut>>> {
    let mut c = s.conn().await?;
    load(&mut c, au.account, id, Need::Member, false).await?;
    Ok(Json(db::rewards(&mut c, id).await?.into_iter().map(reward_out).collect()))
}

#[derive(Deserialize)]
pub struct RewardIn {
    id: Uuid,
    cost: i64,
    #[serde(default)]
    max_claims: Option<u32>,
    sealed_body: B64,
}

pub async fn create_reward(State(s): State<AppState>, au: Authed, Path(id): Path<Uuid>, Json(r): Json<RewardIn>) -> ApiResult<Json<RewardOut>> {
    check_new_id(r.id)?;
    check_sealed(&r.sealed_body)?;
    RewardRule { cost: r.cost, max_claims: r.max_claims }.validate().map_err(rule_err)?;
    let mut tx = s.tx().await?;
    let x = load(&mut tx, au.account, id, Need::Dom, true).await?;
    if db::rewards(&mut tx, id).await?.len() >= MAX_REWARDS {
        return Err(ApiError::Conflict("too_many", "that's a lot of rewards already"));
    }
    let max = r.max_claims.map(|m| m.min(i32::MAX as u32) as i32);
    db::create_reward(&mut tx, r.id, id, r.cost, max, &r.sealed_body).await.map_err(dup)?;
    let row = db::lock_reward(&mut tx, id, r.id).await?.ok_or(ApiError::NotFound)?;
    commit(tx).await?;
    s.poke_partner(&x, au.account);
    Ok(Json(reward_out(row)))
}

#[derive(Deserialize)]
pub struct RewardUpdate {
    #[serde(default)]
    cost: Option<i64>,
    /// `null` removes the limit; absent leaves it alone.
    #[serde(default, deserialize_with = "double_option")]
    max_claims: Option<Option<u32>>,
    #[serde(default)]
    sealed_body: Option<B64>,
    #[serde(default)]
    active: Option<bool>,
}

fn double_option<'de, D, T>(d: D) -> Result<Option<Option<T>>, D::Error>
where
    D: serde::Deserializer<'de>,
    T: Deserialize<'de>,
{
    Option::<T>::deserialize(d).map(Some)
}

pub async fn update_reward(
    State(s): State<AppState>,
    au: Authed,
    Path((id, rid)): Path<(Uuid, Uuid)>,
    Json(r): Json<RewardUpdate>,
) -> ApiResult<Json<RewardOut>> {
    check_sealed_opt(&r.sealed_body)?;
    let mut tx = s.tx().await?;
    load(&mut tx, au.account, id, Need::Dom, true).await?;
    let cur = db::lock_reward(&mut tx, id, rid).await?.ok_or(ApiError::NotFound)?;
    let cost = r.cost.unwrap_or(cur.cost);
    let max = match r.max_claims {
        Some(m) => m,
        None => cur.max_claims.map(|m| m as u32),
    };
    RewardRule { cost, max_claims: max }.validate().map_err(rule_err)?;
    let max_db = r.max_claims.map(|m| m.map(|v| v.min(i32::MAX as u32) as i32));
    db::update_reward(&mut tx, id, rid, r.cost, max_db, r.sealed_body.as_deref(), r.active).await?;
    let row = db::lock_reward(&mut tx, id, rid).await?.ok_or(ApiError::NotFound)?;
    commit(tx).await?;
    Ok(Json(reward_out(row)))
}

pub async fn delete_reward(State(s): State<AppState>, au: Authed, Path((id, rid)): Path<(Uuid, Uuid)>) -> ApiResult<Json<Ok>> {
    let mut c = s.conn().await?;
    load(&mut c, au.account, id, Need::Dom, false).await?;
    if !db::delete_reward(&mut c, id, rid).await? {
        return Err(ApiError::NotFound);
    }
    Ok(Json(OK))
}

// Redemptions -----------------------------------------------------------------------------------

#[derive(Serialize)]
pub struct RedemptionOut {
    id: Uuid,
    reward_id: Uuid,
    cost: i64,
    status: String,
    sealed_body: Option<B64>,
    sealed_reason: Option<B64>,
    created_at: jiff::Timestamp,
    resolved_at: Option<jiff::Timestamp>,
}

pub fn redemption_out(r: db::RedemptionRow) -> RedemptionOut {
    RedemptionOut {
        id: r.id,
        reward_id: r.reward_id,
        cost: r.cost,
        status: r.status,
        sealed_body: r.sealed_body.map(B64),
        sealed_reason: r.sealed_reason.map(B64),
        created_at: r.created_at.to_jiff(),
        resolved_at: r.resolved_at.map(|t| t.to_jiff()),
    }
}

pub async fn list_redemptions(State(s): State<AppState>, au: Authed, Path(id): Path<Uuid>, Query(p): Query<Page>) -> ApiResult<Json<Vec<RedemptionOut>>> {
    let mut c = s.conn().await?;
    load(&mut c, au.account, id, Need::Member, false).await?;
    Ok(Json(db::redemptions(&mut c, id, p.before(), p.limit()).await?.into_iter().map(redemption_out).collect()))
}

#[derive(Deserialize)]
pub struct RedeemIn {
    id: Uuid,
    reward_id: Uuid,
    #[serde(default)]
    sealed_body: Option<B64>,
}

#[derive(Serialize)]
pub struct RedeemOut {
    redemption: RedemptionOut,
    balance: i64,
}

/// The sub spends points on a reward.
pub async fn redeem(State(s): State<AppState>, au: Authed, Path(id): Path<Uuid>, Json(r): Json<RedeemIn>) -> ApiResult<Json<RedeemOut>> {
    check_new_id(r.id)?;
    check_sealed_opt(&r.sealed_body)?;
    let mut tx = s.tx().await?;
    let x = load(&mut tx, au.account, id, Need::Sub, true).await?;
    require_active(&x)?;
    let reward = db::lock_reward(&mut tx, id, r.reward_id).await?.ok_or(ApiError::NotFound)?;
    if !reward.active {
        return Err(ApiError::Conflict("inactive", "that reward isn't available right now"));
    }
    if reward.max_claims.is_some_and(|m| reward.claimed_count >= m) {
        return Err(ApiError::Conflict("sold_out", "that reward is all claimed"));
    }
    if x.balance < reward.cost {
        return Err(ApiError::Conflict("insufficient_points", "not enough points yet"));
    }
    db::create_redemption(&mut tx, r.id, id, reward.id, reward.cost, r.sealed_body.as_deref()).await.map_err(dup)?;
    db::bump_claimed(&mut tx, reward.id, 1).await?;
    let balance = dbledger::append(
        &mut tx,
        dbledger::Entry {
            context_id: id,
            delta: -reward.cost,
            reason: LedgerReason::Redemption.as_str(),
            ref_id: Some(r.id),
            sealed_note: None,
            idempotency_key: Some(&format!("redemption:{}", r.id)),
        },
    )
    .await?
    .unwrap_or(x.balance);
    let row = db::redemptions(&mut tx, id, None, 1).await?.into_iter().find(|d| d.id == r.id).ok_or(ApiError::NotFound)?;
    commit(tx).await?;
    s.poke_partner(&x, au.account);
    Ok(Json(RedeemOut { redemption: redemption_out(row), balance }))
}

pub async fn fulfill(State(s): State<AppState>, au: Authed, Path((id, rid)): Path<(Uuid, Uuid)>) -> ApiResult<Json<Ok>> {
    let mut tx = s.tx().await?;
    let x = load(&mut tx, au.account, id, Need::Dom, true).await?;
    db::resolve_redemption(&mut tx, id, rid, "fulfilled", None)
        .await?
        .ok_or(ApiError::Conflict("not_claimed", "that one's already been handled"))?;
    commit(tx).await?;
    s.poke_partner(&x, au.account);
    Ok(Json(OK))
}

/// The dom declines a redemption; the points go back to the sub.
pub async fn decline(State(s): State<AppState>, au: Authed, Path((id, rid)): Path<(Uuid, Uuid)>, Json(r): Json<ReasonIn>) -> ApiResult<Json<BalanceOut>> {
    check_sealed_opt(&r.sealed_reason)?;
    let mut tx = s.tx().await?;
    let x = load(&mut tx, au.account, id, Need::Dom, true).await?;
    let red = db::resolve_redemption(&mut tx, id, rid, "declined", r.sealed_reason.as_deref())
        .await?
        .ok_or(ApiError::Conflict("not_claimed", "that one's already been handled"))?;
    db::bump_claimed(&mut tx, red.reward_id, -1).await?;
    let balance = dbledger::append(
        &mut tx,
        dbledger::Entry {
            context_id: id,
            delta: red.cost,
            reason: LedgerReason::Refund.as_str(),
            ref_id: Some(rid),
            sealed_note: None,
            idempotency_key: Some(&format!("refund:{rid}")),
        },
    )
    .await?
    .unwrap_or(x.balance);
    commit(tx).await?;
    s.poke_partner(&x, au.account);
    Ok(Json(BalanceOut { balance }))
}

// Ledger -----------------------------------------------------------------------------------------

#[derive(Serialize)]
pub struct LedgerOut {
    id: Uuid,
    delta: i64,
    reason: String,
    ref_id: Option<Uuid>,
    sealed_note: Option<B64>,
    created_at: jiff::Timestamp,
}

pub fn ledger_out(r: dbledger::LedgerRow) -> LedgerOut {
    LedgerOut { id: r.id, delta: r.delta, reason: r.reason, ref_id: r.ref_id, sealed_note: r.sealed_note.map(B64), created_at: r.created_at.to_jiff() }
}

pub async fn ledger(State(s): State<AppState>, au: Authed, Path(id): Path<Uuid>, Query(p): Query<Page>) -> ApiResult<Json<Vec<LedgerOut>>> {
    let mut c = s.conn().await?;
    load(&mut c, au.account, id, Need::Member, false).await?;
    Ok(Json(dbledger::entries(&mut c, id, p.before(), p.limit()).await?.into_iter().map(ledger_out).collect()))
}

#[derive(Deserialize)]
pub struct AdjustIn {
    delta: i64,
    #[serde(default)]
    sealed_note: Option<B64>,
    /// Client-chosen key so a retried request doesn't double-apply.
    idempotency_key: String,
}

/// The dom hands out (or takes away) points by hand.
pub async fn adjust(State(s): State<AppState>, au: Authed, Path(id): Path<Uuid>, Json(r): Json<AdjustIn>) -> ApiResult<Json<BalanceOut>> {
    check_sealed_opt(&r.sealed_note)?;
    if r.delta == 0 || r.delta.unsigned_abs() > hipuppy_model::MAX_POINT_DELTA as u64 {
        return Err(ApiError::bad("bad_delta", "points change is out of range"));
    }
    if r.idempotency_key.is_empty() || r.idempotency_key.len() > 64 {
        return Err(ApiError::bad("bad_key", "idempotency key must be 1-64 characters"));
    }
    let mut tx = s.tx().await?;
    let x = load(&mut tx, au.account, id, Need::Dom, true).await?;
    require_active(&x)?;
    let balance = dbledger::append(
        &mut tx,
        dbledger::Entry {
            context_id: id,
            delta: r.delta,
            reason: LedgerReason::Manual.as_str(),
            ref_id: None,
            sealed_note: r.sealed_note.as_deref(),
            idempotency_key: Some(&format!("manual:{id}:{}", r.idempotency_key)),
        },
    )
    .await?
    .unwrap_or(x.balance);
    commit(tx).await?;
    s.poke_partner(&x, au.account);
    Ok(Json(BalanceOut { balance }))
}
