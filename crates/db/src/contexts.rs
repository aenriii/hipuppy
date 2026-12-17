//! Context requests and contexts (dom/sub relationships).

use sqlx::{FromRow, PgConnection};
use uuid::Uuid;

use crate::{Result, Ts};

#[derive(Debug, Clone, FromRow)]
pub struct RequestRow {
    pub id: Uuid,
    pub from_id: Uuid,
    pub to_id: Uuid,
    pub from_role: String,
    pub status: String,
    pub sealed_body: Option<Vec<u8>>,
    pub created_at: Ts,
    pub responded_at: Option<Ts>,
    pub from_username: Option<String>,
    pub to_username: Option<String>,
}

const REQUEST_SELECT: &str = "SELECT r.*, fu.username AS from_username, tu.username AS to_username
     FROM context_requests r
     LEFT JOIN usernames fu ON fu.account_id = r.from_id
     LEFT JOIN usernames tu ON tu.account_id = r.to_id";

pub async fn create_request(
    c: &mut PgConnection,
    id: Uuid,
    from: Uuid,
    to: Uuid,
    from_role: &str,
    sealed_body: Option<&[u8]>,
) -> Result<()> {
    sqlx::query("INSERT INTO context_requests (id, from_id, to_id, from_role, sealed_body) VALUES ($1, $2, $3, $4, $5)")
        .bind(id)
        .bind(from)
        .bind(to)
        .bind(from_role)
        .bind(sealed_body)
        .execute(c)
        .await?;
    Ok(())
}

pub async fn get_request(c: &mut PgConnection, id: Uuid) -> Result<Option<RequestRow>> {
    Ok(sqlx::query_as(&format!("{REQUEST_SELECT} WHERE r.id = $1")).bind(id).fetch_optional(c).await?)
}

/// Pending requests to or from an account.
pub async fn pending_requests(c: &mut PgConnection, account: Uuid) -> Result<Vec<RequestRow>> {
    Ok(sqlx::query_as(&format!(
        "{REQUEST_SELECT} WHERE r.status = 'pending' AND (r.from_id = $1 OR r.to_id = $1) ORDER BY r.created_at DESC"
    ))
    .bind(account)
    .fetch_all(c)
    .await?)
}

pub async fn pending_outgoing_count(c: &mut PgConnection, account: Uuid) -> Result<i64> {
    Ok(sqlx::query_scalar("SELECT count(*) FROM context_requests WHERE from_id = $1 AND status = 'pending'")
        .bind(account)
        .fetch_one(c)
        .await?)
}

/// Moves a pending request to a final status. False if it wasn't pending.
pub async fn resolve_request(c: &mut PgConnection, id: Uuid, status: &str) -> Result<bool> {
    let r = sqlx::query("UPDATE context_requests SET status = $2, responded_at = now() WHERE id = $1 AND status = 'pending'")
        .bind(id)
        .bind(status)
        .execute(c)
        .await?;
    Ok(r.rows_affected() == 1)
}

// Contexts ---------------------------------------------------------------------

#[derive(Debug, Clone, FromRow)]
pub struct ContextRow {
    pub id: Uuid,
    pub dom_id: Uuid,
    pub sub_id: Uuid,
    pub key_sealer_id: Uuid,
    pub status: String,
    pub tz: String,
    pub balance: i64,
    pub created_at: Ts,
    pub paused_at: Option<Ts>,
    pub resumed_at: Option<Ts>,
    pub sealed_meta: Option<Vec<u8>>,
    pub meta_version: i32,
    pub sealed_limits: Option<Vec<u8>>,
    pub limits_version: i32,
    pub limits_ack_version: i32,
}

impl ContextRow {
    pub fn is_member(&self, account: Uuid) -> bool {
        self.dom_id == account || self.sub_id == account
    }
    pub fn is_solo(&self) -> bool {
        self.dom_id == self.sub_id
    }
    pub fn partner_of(&self, account: Uuid) -> Uuid {
        if self.dom_id == account { self.sub_id } else { self.dom_id }
    }
}

pub struct NewContext<'a> {
    pub id: Uuid,
    pub dom_id: Uuid,
    pub sub_id: Uuid,
    pub key_sealer_id: Uuid,
    pub tz: &'a str,
}

pub async fn create_context(c: &mut PgConnection, n: NewContext<'_>) -> Result<()> {
    sqlx::query("INSERT INTO contexts (id, dom_id, sub_id, key_sealer_id, tz) VALUES ($1, $2, $3, $4, $5)")
        .bind(n.id)
        .bind(n.dom_id)
        .bind(n.sub_id)
        .bind(n.key_sealer_id)
        .bind(n.tz)
        .execute(c)
        .await?;
    Ok(())
}

pub async fn context_exists_between(c: &mut PgConnection, dom: Uuid, sub: Uuid) -> Result<bool> {
    Ok(sqlx::query_scalar("SELECT EXISTS (SELECT 1 FROM contexts WHERE dom_id = $1 AND sub_id = $2)")
        .bind(dom)
        .bind(sub)
        .fetch_one(c)
        .await?)
}

pub async fn put_context_key(c: &mut PgConnection, context: Uuid, account: Uuid, sealed: &serde_json::Value) -> Result<()> {
    sqlx::query(
        "INSERT INTO context_keys (context_id, account_id, sealed) VALUES ($1, $2, $3)
         ON CONFLICT (context_id, account_id) DO UPDATE SET sealed = excluded.sealed",
    )
    .bind(context)
    .bind(account)
    .bind(sealed)
    .execute(c)
    .await?;
    Ok(())
}

pub async fn context_key(c: &mut PgConnection, context: Uuid, account: Uuid) -> Result<Option<serde_json::Value>> {
    Ok(sqlx::query_scalar("SELECT sealed FROM context_keys WHERE context_id = $1 AND account_id = $2")
        .bind(context)
        .bind(account)
        .fetch_optional(c)
        .await?)
}

pub async fn get_context(c: &mut PgConnection, id: Uuid) -> Result<Option<ContextRow>> {
    Ok(sqlx::query_as("SELECT * FROM contexts WHERE id = $1").bind(id).fetch_optional(c).await?)
}

/// Locks the context row for the rest of the transaction. Every balance
/// change goes through this, so concurrent claims can't overspend.
pub async fn lock_context(c: &mut PgConnection, id: Uuid) -> Result<Option<ContextRow>> {
    Ok(sqlx::query_as("SELECT * FROM contexts WHERE id = $1 FOR UPDATE").bind(id).fetch_optional(c).await?)
}

pub async fn contexts_of(c: &mut PgConnection, account: Uuid) -> Result<Vec<ContextRow>> {
    Ok(sqlx::query_as("SELECT * FROM contexts WHERE dom_id = $1 OR sub_id = $1 ORDER BY created_at")
        .bind(account)
        .fetch_all(c)
        .await?)
}

pub async fn set_status(c: &mut PgConnection, id: Uuid, status: &str) -> Result<()> {
    let sql = match status {
        "paused" => "UPDATE contexts SET status = 'paused', paused_at = now() WHERE id = $1 AND status = 'active'",
        "active" => "UPDATE contexts SET status = 'active', resumed_at = now() WHERE id = $1 AND status = 'paused'",
        _ => "UPDATE contexts SET status = 'ended' WHERE id = $1",
    };
    sqlx::query(sql).bind(id).execute(c).await?;
    Ok(())
}

pub async fn set_tz(c: &mut PgConnection, id: Uuid, tz: &str) -> Result<()> {
    sqlx::query("UPDATE contexts SET tz = $2 WHERE id = $1").bind(id).bind(tz).execute(c).await?;
    Ok(())
}

/// Optimistic update of the shared meta: only applies if `base_version` is
/// still current. Returns the new version, or `None` on conflict.
pub async fn set_meta(c: &mut PgConnection, id: Uuid, sealed: &[u8], base_version: i32) -> Result<Option<i32>> {
    Ok(sqlx::query_scalar(
        "UPDATE contexts SET sealed_meta = $2, meta_version = meta_version + 1
         WHERE id = $1 AND meta_version = $3 RETURNING meta_version",
    )
    .bind(id)
    .bind(sealed)
    .bind(base_version)
    .fetch_optional(c)
    .await?)
}

pub async fn set_limits(c: &mut PgConnection, id: Uuid, sealed: &[u8], base_version: i32) -> Result<Option<i32>> {
    Ok(sqlx::query_scalar(
        "UPDATE contexts SET sealed_limits = $2, limits_version = limits_version + 1
         WHERE id = $1 AND limits_version = $3 RETURNING limits_version",
    )
    .bind(id)
    .bind(sealed)
    .bind(base_version)
    .fetch_optional(c)
    .await?)
}

pub async fn ack_limits(c: &mut PgConnection, id: Uuid, version: i32) -> Result<bool> {
    let r = sqlx::query("UPDATE contexts SET limits_ack_version = $2 WHERE id = $1 AND limits_version = $2")
        .bind(id)
        .bind(version)
        .execute(c)
        .await?;
    Ok(r.rows_affected() == 1)
}

pub async fn delete_context(c: &mut PgConnection, id: Uuid, notify: Option<Uuid>) -> Result<()> {
    if let Some(partner) = notify {
        sqlx::query("INSERT INTO notices (id, account_id, kind) VALUES ($1, $2, 'partner_left')")
            .bind(Uuid::now_v7())
            .bind(partner)
            .execute(&mut *c)
            .await?;
    }
    sqlx::query("DELETE FROM contexts WHERE id = $1").bind(id).execute(c).await?;
    Ok(())
}

// Check-ins ------------------------------------------------------------------------

#[derive(Debug, Clone, FromRow)]
pub struct CheckInRow {
    pub id: Uuid,
    pub account_id: Uuid,
    pub sealed_body: Vec<u8>,
    pub created_at: Ts,
}

pub async fn add_checkin(c: &mut PgConnection, id: Uuid, context: Uuid, account: Uuid, sealed: &[u8]) -> Result<()> {
    sqlx::query("INSERT INTO checkins (id, context_id, account_id, sealed_body) VALUES ($1, $2, $3, $4)")
        .bind(id)
        .bind(context)
        .bind(account)
        .bind(sealed)
        .execute(c)
        .await?;
    Ok(())
}

pub async fn checkins(c: &mut PgConnection, context: Uuid, limit: i64) -> Result<Vec<CheckInRow>> {
    Ok(sqlx::query_as(
        "SELECT id, account_id, sealed_body, created_at FROM checkins WHERE context_id = $1 ORDER BY created_at DESC LIMIT $2",
    )
    .bind(context)
    .bind(limit)
    .fetch_all(c)
    .await?)
}
