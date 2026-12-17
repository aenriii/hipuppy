//! The blind blob relay's bookkeeping. Nothing here links a blob to an
//! account or context; ids and tokens are stored only as hashes.

use sqlx::PgConnection;

use crate::Result;

/// Counts tickets issued to an account today; false when over `daily_limit`.
pub async fn take_quota(c: &mut PgConnection, account: uuid::Uuid, n: i32, daily_limit: i32) -> Result<bool> {
    let issued: i32 = sqlx::query_scalar(
        "INSERT INTO blob_quota (account_id, day, issued) VALUES ($1, current_date, $2)
         ON CONFLICT (account_id, day) DO UPDATE SET issued = blob_quota.issued + $2
         RETURNING issued",
    )
    .bind(account)
    .bind(n)
    .fetch_one(c)
    .await?;
    Ok(issued <= daily_limit)
}

pub async fn add_ticket(c: &mut PgConnection, ticket_hash: &[u8], ttl_secs: i64) -> Result<()> {
    sqlx::query("INSERT INTO blob_tickets (ticket_hash, expires_at) VALUES ($1, now() + make_interval(secs => $2))")
        .bind(ticket_hash)
        .bind(ttl_secs as f64)
        .execute(c)
        .await?;
    Ok(())
}

pub async fn redeem_ticket(c: &mut PgConnection, ticket_hash: &[u8]) -> Result<bool> {
    let r = sqlx::query("DELETE FROM blob_tickets WHERE ticket_hash = $1 AND expires_at > now()")
        .bind(ticket_hash)
        .execute(c)
        .await?;
    Ok(r.rows_affected() == 1)
}

pub async fn add_blob(c: &mut PgConnection, id_hash: &[u8], delete_token_hash: &[u8], size: i32, ttl_days: i32) -> Result<()> {
    sqlx::query(
        "INSERT INTO blobs (id_hash, delete_token_hash, size, expires_at) VALUES ($1, $2, $3, now() + make_interval(days => $4))",
    )
    .bind(id_hash)
    .bind(delete_token_hash)
    .bind(size)
    .bind(ttl_days)
    .execute(c)
    .await?;
    Ok(())
}

pub async fn blob_exists(c: &mut PgConnection, id_hash: &[u8]) -> Result<bool> {
    Ok(sqlx::query_scalar("SELECT EXISTS (SELECT 1 FROM blobs WHERE id_hash = $1 AND expires_at > now())")
        .bind(id_hash)
        .fetch_one(c)
        .await?)
}

pub async fn delete_blob(c: &mut PgConnection, id_hash: &[u8], delete_token_hash: &[u8]) -> Result<bool> {
    let r = sqlx::query("DELETE FROM blobs WHERE id_hash = $1 AND delete_token_hash = $2")
        .bind(id_hash)
        .bind(delete_token_hash)
        .execute(c)
        .await?;
    Ok(r.rows_affected() == 1)
}

/// Removes expired blob rows and returns their id hashes so the caller can
/// delete the files.
pub async fn expire_blobs(c: &mut PgConnection, limit: i64) -> Result<Vec<Vec<u8>>> {
    Ok(sqlx::query_scalar(
        "DELETE FROM blobs WHERE id_hash IN (SELECT id_hash FROM blobs WHERE expires_at < now() LIMIT $1) RETURNING id_hash",
    )
    .bind(limit)
    .fetch_all(c)
    .await?)
}

pub async fn all_blob_hashes(c: &mut PgConnection) -> Result<Vec<Vec<u8>>> {
    Ok(sqlx::query_scalar("SELECT id_hash FROM blobs").fetch_all(c).await?)
}
