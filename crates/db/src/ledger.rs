//! The append-only points ledger. Always call [`append`] inside a
//! transaction that holds the context row lock.

use sqlx::{FromRow, PgConnection};
use uuid::Uuid;

use crate::{Result, Ts};

#[derive(Debug, Clone, FromRow)]
pub struct LedgerRow {
    pub id: Uuid,
    pub context_id: Uuid,
    pub delta: i64,
    pub reason: String,
    pub ref_id: Option<Uuid>,
    pub sealed_note: Option<Vec<u8>>,
    pub created_at: Ts,
}

pub struct Entry<'a> {
    pub context_id: Uuid,
    pub delta: i64,
    pub reason: &'a str,
    pub ref_id: Option<Uuid>,
    pub sealed_note: Option<&'a [u8]>,
    pub idempotency_key: Option<&'a str>,
}

/// Appends an entry and updates the cached balance. Returns the new balance,
/// or `None` if the idempotency key was already used.
pub async fn append(c: &mut PgConnection, e: Entry<'_>) -> Result<Option<i64>> {
    let r = sqlx::query(
        "INSERT INTO ledger (id, context_id, delta, reason, ref_id, sealed_note, idempotency_key)
         VALUES ($1, $2, $3, $4, $5, $6, $7) ON CONFLICT (idempotency_key) DO NOTHING",
    )
    .bind(Uuid::now_v7())
    .bind(e.context_id)
    .bind(e.delta)
    .bind(e.reason)
    .bind(e.ref_id)
    .bind(e.sealed_note)
    .bind(e.idempotency_key)
    .execute(&mut *c)
    .await?;
    if r.rows_affected() == 0 {
        return Ok(None);
    }
    let balance: i64 = sqlx::query_scalar("UPDATE contexts SET balance = balance + $2 WHERE id = $1 RETURNING balance")
        .bind(e.context_id)
        .bind(e.delta)
        .fetch_one(c)
        .await?;
    Ok(Some(balance))
}

pub async fn entries(c: &mut PgConnection, context: Uuid, before: Option<Ts>, limit: i64) -> Result<Vec<LedgerRow>> {
    Ok(sqlx::query_as(
        "SELECT id, context_id, delta, reason, ref_id, sealed_note, created_at FROM ledger
         WHERE context_id = $1 AND ($2::timestamptz IS NULL OR created_at < $2)
         ORDER BY created_at DESC, id DESC LIMIT $3",
    )
    .bind(context)
    .bind(before)
    .bind(limit)
    .fetch_all(c)
    .await?)
}

/// Recomputes a balance from scratch (for consistency checks in tests).
pub async fn sum(c: &mut PgConnection, context: Uuid) -> Result<i64> {
    Ok(sqlx::query_scalar("SELECT coalesce(sum(delta), 0)::bigint FROM ledger WHERE context_id = $1")
        .bind(context)
        .fetch_one(c)
        .await?)
}
