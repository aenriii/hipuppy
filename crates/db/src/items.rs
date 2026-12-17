//! Actions, completions, period closes, rewards and redemptions.

use sqlx::{FromRow, PgConnection};
use uuid::Uuid;

use crate::{Result, Ts};

// Actions -------------------------------------------------------------------------

#[derive(Debug, Clone, FromRow)]
pub struct ActionRow {
    pub id: Uuid,
    pub context_id: Uuid,
    pub rule: serde_json::Value,
    pub sealed_body: Vec<u8>,
    pub active: bool,
    pub created_at: Ts,
    pub updated_at: Ts,
    pub evaluate_from: Ts,
}

pub async fn create_action(c: &mut PgConnection, id: Uuid, context: Uuid, rule: &serde_json::Value, sealed: &[u8]) -> Result<()> {
    sqlx::query("INSERT INTO actions (id, context_id, rule, sealed_body) VALUES ($1, $2, $3, $4)")
        .bind(id)
        .bind(context)
        .bind(rule)
        .bind(sealed)
        .execute(c)
        .await?;
    Ok(())
}

pub async fn get_action(c: &mut PgConnection, context: Uuid, id: Uuid) -> Result<Option<ActionRow>> {
    Ok(sqlx::query_as("SELECT * FROM actions WHERE context_id = $1 AND id = $2")
        .bind(context)
        .bind(id)
        .fetch_optional(c)
        .await?)
}

pub async fn actions(c: &mut PgConnection, context: Uuid) -> Result<Vec<ActionRow>> {
    Ok(sqlx::query_as("SELECT * FROM actions WHERE context_id = $1 ORDER BY created_at")
        .bind(context)
        .fetch_all(c)
        .await?)
}

/// Updates an action. A changed rule restarts period evaluation from now, so
/// a new goal never judges a period that ran under the old one.
pub async fn update_action(
    c: &mut PgConnection,
    context: Uuid,
    id: Uuid,
    rule: Option<&serde_json::Value>,
    sealed: Option<&[u8]>,
    active: Option<bool>,
) -> Result<bool> {
    let r = sqlx::query(
        "UPDATE actions SET
             rule = coalesce($3, rule),
             sealed_body = coalesce($4, sealed_body),
             active = coalesce($5, active),
             evaluate_from = CASE WHEN ($3 IS NOT NULL AND $3 <> rule) OR ($5 AND NOT active) THEN now() ELSE evaluate_from END,
             updated_at = now()
         WHERE context_id = $1 AND id = $2",
    )
    .bind(context)
    .bind(id)
    .bind(rule)
    .bind(sealed)
    .bind(active)
    .execute(c)
    .await?;
    Ok(r.rows_affected() == 1)
}

pub async fn delete_action(c: &mut PgConnection, context: Uuid, id: Uuid) -> Result<bool> {
    let r = sqlx::query("DELETE FROM actions WHERE context_id = $1 AND id = $2").bind(context).bind(id).execute(c).await?;
    Ok(r.rows_affected() == 1)
}

/// An action due for period evaluation, joined with what the worker needs
/// from its context.
#[derive(Debug, Clone, FromRow)]
pub struct DueAction {
    pub id: Uuid,
    pub context_id: Uuid,
    pub rule: serde_json::Value,
    pub evaluate_from: Ts,
    pub tz: String,
    pub status: String,
    pub paused_at: Option<Ts>,
    pub resumed_at: Option<Ts>,
}

/// Active actions with a goal, in contexts that haven't ended.
pub async fn goal_actions(c: &mut PgConnection) -> Result<Vec<DueAction>> {
    Ok(sqlx::query_as(
        "SELECT a.id, a.context_id, a.rule, a.evaluate_from, x.tz, x.status, x.paused_at, x.resumed_at
         FROM actions a JOIN contexts x ON x.id = a.context_id
         WHERE a.active AND x.status <> 'ended' AND a.rule->'goal'->>'kind' <> 'none'",
    )
    .fetch_all(c)
    .await?)
}

pub async fn advance_evaluation(c: &mut PgConnection, action: Uuid, to: Ts) -> Result<()> {
    sqlx::query("UPDATE actions SET evaluate_from = $2 WHERE id = $1 AND evaluate_from < $2")
        .bind(action)
        .bind(to)
        .execute(c)
        .await?;
    Ok(())
}

// Completions ------------------------------------------------------------------------

#[derive(Debug, Clone, FromRow)]
pub struct CompletionRow {
    pub id: Uuid,
    pub context_id: Uuid,
    pub action_id: Uuid,
    pub period_key: String,
    pub marked_by: Option<Uuid>,
    pub points: i32,
    pub has_proof: bool,
    pub sealed_body: Option<Vec<u8>>,
    pub created_at: Ts,
    pub voided_at: Option<Ts>,
    pub sealed_void_reason: Option<Vec<u8>>,
}

pub struct NewCompletion<'a> {
    pub id: Uuid,
    pub context_id: Uuid,
    pub action_id: Uuid,
    pub period_key: &'a str,
    pub marked_by: Uuid,
    pub points: i32,
    pub has_proof: bool,
    pub sealed_body: Option<&'a [u8]>,
}

pub async fn create_completion(c: &mut PgConnection, n: NewCompletion<'_>) -> Result<()> {
    sqlx::query(
        "INSERT INTO completions (id, context_id, action_id, period_key, marked_by, points, has_proof, sealed_body)
         VALUES ($1, $2, $3, $4, $5, $6, $7, $8)",
    )
    .bind(n.id)
    .bind(n.context_id)
    .bind(n.action_id)
    .bind(n.period_key)
    .bind(n.marked_by)
    .bind(n.points)
    .bind(n.has_proof)
    .bind(n.sealed_body)
    .execute(c)
    .await?;
    Ok(())
}

pub async fn count_in_period(c: &mut PgConnection, action: Uuid, period_key: &str) -> Result<i64> {
    Ok(sqlx::query_scalar("SELECT count(*) FROM completions WHERE action_id = $1 AND period_key = $2 AND voided_at IS NULL")
        .bind(action)
        .bind(period_key)
        .fetch_one(c)
        .await?)
}

pub async fn get_completion(c: &mut PgConnection, context: Uuid, id: Uuid) -> Result<Option<CompletionRow>> {
    Ok(sqlx::query_as("SELECT * FROM completions WHERE context_id = $1 AND id = $2")
        .bind(context)
        .bind(id)
        .fetch_optional(c)
        .await?)
}

pub async fn completions(c: &mut PgConnection, context: Uuid, action: Option<Uuid>, before: Option<Ts>, limit: i64) -> Result<Vec<CompletionRow>> {
    Ok(sqlx::query_as(
        "SELECT * FROM completions
         WHERE context_id = $1 AND ($2::uuid IS NULL OR action_id = $2) AND ($3::timestamptz IS NULL OR created_at < $3)
         ORDER BY created_at DESC LIMIT $4",
    )
    .bind(context)
    .bind(action)
    .bind(before)
    .bind(limit)
    .fetch_all(c)
    .await?)
}

pub async fn void_completion(c: &mut PgConnection, context: Uuid, id: Uuid, sealed_reason: Option<&[u8]>) -> Result<bool> {
    let r = sqlx::query(
        "UPDATE completions SET voided_at = now(), sealed_void_reason = $3
         WHERE context_id = $1 AND id = $2 AND voided_at IS NULL",
    )
    .bind(context)
    .bind(id)
    .bind(sealed_reason)
    .execute(c)
    .await?;
    Ok(r.rows_affected() == 1)
}

// Period closes --------------------------------------------------------------------

/// Records a closed period. False if it was already closed (idempotent).
pub async fn close_period(c: &mut PgConnection, action: Uuid, key: &str, outcome: &str, count: i32, delta: i32) -> Result<bool> {
    let r = sqlx::query(
        "INSERT INTO period_closes (action_id, period_key, outcome, count, delta) VALUES ($1, $2, $3, $4, $5)
         ON CONFLICT DO NOTHING",
    )
    .bind(action)
    .bind(key)
    .bind(outcome)
    .bind(count)
    .bind(delta)
    .execute(c)
    .await?;
    Ok(r.rows_affected() == 1)
}

#[derive(Debug, Clone, FromRow)]
pub struct CloseRow {
    pub period_key: String,
    pub outcome: String,
    pub count: i32,
    pub delta: i32,
    pub closed_at: Ts,
}

pub async fn recent_closes(c: &mut PgConnection, action: Uuid, limit: i64) -> Result<Vec<CloseRow>> {
    Ok(sqlx::query_as(
        "SELECT period_key, outcome, count, delta, closed_at FROM period_closes WHERE action_id = $1 ORDER BY closed_at DESC LIMIT $2",
    )
    .bind(action)
    .bind(limit)
    .fetch_all(c)
    .await?)
}

/// Current streak: consecutive successful closes, newest first. Forgiven
/// periods (paused) neither break nor extend a streak.
pub async fn streak(c: &mut PgConnection, action: Uuid) -> Result<i64> {
    Ok(sqlx::query_scalar(
        "WITH ordered AS (
             SELECT outcome, row_number() OVER (ORDER BY closed_at DESC) AS rn
             FROM period_closes WHERE action_id = $1 AND outcome <> 'forgiven'
         )
         SELECT coalesce(min(rn) - 1, (SELECT count(*) FROM ordered))
         FROM ordered WHERE outcome <> 'success'",
    )
    .bind(action)
    .fetch_one(c)
    .await?)
}

// Rewards ------------------------------------------------------------------------------

#[derive(Debug, Clone, FromRow)]
pub struct RewardRow {
    pub id: Uuid,
    pub context_id: Uuid,
    pub cost: i64,
    pub max_claims: Option<i32>,
    pub claimed_count: i32,
    pub active: bool,
    pub sealed_body: Vec<u8>,
    pub created_at: Ts,
    pub updated_at: Ts,
}

pub async fn create_reward(c: &mut PgConnection, id: Uuid, context: Uuid, cost: i64, max_claims: Option<i32>, sealed: &[u8]) -> Result<()> {
    sqlx::query("INSERT INTO rewards (id, context_id, cost, max_claims, sealed_body) VALUES ($1, $2, $3, $4, $5)")
        .bind(id)
        .bind(context)
        .bind(cost)
        .bind(max_claims)
        .bind(sealed)
        .execute(c)
        .await?;
    Ok(())
}

pub async fn rewards(c: &mut PgConnection, context: Uuid) -> Result<Vec<RewardRow>> {
    Ok(sqlx::query_as("SELECT * FROM rewards WHERE context_id = $1 ORDER BY cost, created_at")
        .bind(context)
        .fetch_all(c)
        .await?)
}

pub async fn lock_reward(c: &mut PgConnection, context: Uuid, id: Uuid) -> Result<Option<RewardRow>> {
    Ok(sqlx::query_as("SELECT * FROM rewards WHERE context_id = $1 AND id = $2 FOR UPDATE")
        .bind(context)
        .bind(id)
        .fetch_optional(c)
        .await?)
}

pub async fn update_reward(
    c: &mut PgConnection,
    context: Uuid,
    id: Uuid,
    cost: Option<i64>,
    max_claims: Option<Option<i32>>,
    sealed: Option<&[u8]>,
    active: Option<bool>,
) -> Result<bool> {
    let r = sqlx::query(
        "UPDATE rewards SET
             cost = coalesce($3, cost),
             max_claims = CASE WHEN $4 THEN $5 ELSE max_claims END,
             sealed_body = coalesce($6, sealed_body),
             active = coalesce($7, active),
             updated_at = now()
         WHERE context_id = $1 AND id = $2",
    )
    .bind(context)
    .bind(id)
    .bind(cost)
    .bind(max_claims.is_some())
    .bind(max_claims.flatten())
    .bind(sealed)
    .bind(active)
    .execute(c)
    .await?;
    Ok(r.rows_affected() == 1)
}

pub async fn delete_reward(c: &mut PgConnection, context: Uuid, id: Uuid) -> Result<bool> {
    let r = sqlx::query("DELETE FROM rewards WHERE context_id = $1 AND id = $2").bind(context).bind(id).execute(c).await?;
    Ok(r.rows_affected() == 1)
}

pub async fn bump_claimed(c: &mut PgConnection, id: Uuid, by: i32) -> Result<()> {
    sqlx::query("UPDATE rewards SET claimed_count = claimed_count + $2 WHERE id = $1").bind(id).bind(by).execute(c).await?;
    Ok(())
}

// Redemptions ------------------------------------------------------------------------------

#[derive(Debug, Clone, FromRow)]
pub struct RedemptionRow {
    pub id: Uuid,
    pub context_id: Uuid,
    pub reward_id: Uuid,
    pub cost: i64,
    pub status: String,
    pub sealed_body: Option<Vec<u8>>,
    pub sealed_reason: Option<Vec<u8>>,
    pub created_at: Ts,
    pub resolved_at: Option<Ts>,
}

pub async fn create_redemption(c: &mut PgConnection, id: Uuid, context: Uuid, reward: Uuid, cost: i64, sealed: Option<&[u8]>) -> Result<()> {
    sqlx::query("INSERT INTO redemptions (id, context_id, reward_id, cost, sealed_body) VALUES ($1, $2, $3, $4, $5)")
        .bind(id)
        .bind(context)
        .bind(reward)
        .bind(cost)
        .bind(sealed)
        .execute(c)
        .await?;
    Ok(())
}

pub async fn redemptions(c: &mut PgConnection, context: Uuid, before: Option<Ts>, limit: i64) -> Result<Vec<RedemptionRow>> {
    Ok(sqlx::query_as(
        "SELECT * FROM redemptions WHERE context_id = $1 AND ($2::timestamptz IS NULL OR created_at < $2)
         ORDER BY created_at DESC LIMIT $3",
    )
    .bind(context)
    .bind(before)
    .bind(limit)
    .fetch_all(c)
    .await?)
}

/// Moves a claimed redemption to fulfilled/declined. Returns the row as it
/// was, or `None` if it wasn't in `claimed`.
pub async fn resolve_redemption(c: &mut PgConnection, context: Uuid, id: Uuid, status: &str, sealed_reason: Option<&[u8]>) -> Result<Option<RedemptionRow>> {
    Ok(sqlx::query_as(
        "UPDATE redemptions SET status = $3, sealed_reason = $4, resolved_at = now()
         WHERE context_id = $1 AND id = $2 AND status = 'claimed' RETURNING *",
    )
    .bind(context)
    .bind(id)
    .bind(status)
    .bind(sealed_reason)
    .fetch_optional(c)
    .await?)
}
