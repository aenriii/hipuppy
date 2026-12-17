use sqlx::{FromRow, PgConnection};
use uuid::Uuid;

use crate::{Result, Ts};

#[derive(Debug, Clone, FromRow)]
pub struct AccountRow {
    pub id: Uuid,
    pub created_at: Ts,
    pub sign_pk: String,
    pub enc_pk: String,
    pub enc_binding: String,
    pub sealed_identity: Vec<u8>,
    pub sealed_profile: Option<Vec<u8>>,
    pub recovery_pk: String,
    pub age_attested_at: Ts,
    pub terms_version: i32,
    pub banned_at: Option<Ts>,
}

pub struct NewAccount<'a> {
    pub id: Uuid,
    pub sign_pk: &'a str,
    pub enc_pk: &'a str,
    pub enc_binding: &'a str,
    pub sealed_identity: &'a [u8],
    pub recovery_pk: &'a str,
    pub terms_version: i32,
}

pub async fn create(c: &mut PgConnection, a: NewAccount<'_>) -> Result<()> {
    sqlx::query(
        "INSERT INTO accounts (id, sign_pk, enc_pk, enc_binding, sealed_identity, recovery_pk, age_attested_at, terms_version)
         VALUES ($1, $2, $3, $4, $5, $6, now(), $7)",
    )
    .bind(a.id)
    .bind(a.sign_pk)
    .bind(a.enc_pk)
    .bind(a.enc_binding)
    .bind(a.sealed_identity)
    .bind(a.recovery_pk)
    .bind(a.terms_version)
    .execute(c)
    .await?;
    Ok(())
}

pub async fn get(c: &mut PgConnection, id: Uuid) -> Result<Option<AccountRow>> {
    Ok(sqlx::query_as("SELECT * FROM accounts WHERE id = $1").bind(id).fetch_optional(c).await?)
}

pub async fn set_profile(c: &mut PgConnection, id: Uuid, sealed: Option<&[u8]>) -> Result<()> {
    sqlx::query("UPDATE accounts SET sealed_profile = $2 WHERE id = $1").bind(id).bind(sealed).execute(c).await?;
    Ok(())
}

pub async fn set_banned(c: &mut PgConnection, id: Uuid, banned: bool) -> Result<bool> {
    let r = sqlx::query("UPDATE accounts SET banned_at = CASE WHEN $2 THEN now() ELSE NULL END WHERE id = $1")
        .bind(id)
        .bind(banned)
        .execute(&mut *c)
        .await?;
    if banned {
        sqlx::query("DELETE FROM sessions WHERE account_id = $1").bind(id).execute(c).await?;
    }
    Ok(r.rows_affected() == 1)
}

/// Deletes the account and, through cascades, every credential, session,
/// wrapped key, context and record it was part of. Partners of deleted
/// contexts get a notice. The username goes into cooldown.
pub async fn delete(c: &mut PgConnection, id: Uuid) -> Result<()> {
    sqlx::query(
        "INSERT INTO notices (id, account_id, kind)
         SELECT gen_random_uuid(), CASE WHEN dom_id = $1 THEN sub_id ELSE dom_id END, 'partner_left'
         FROM contexts WHERE (dom_id = $1 OR sub_id = $1) AND dom_id <> sub_id",
    )
    .bind(id)
    .execute(&mut *c)
    .await?;
    sqlx::query(
        "INSERT INTO username_cooldowns (username, until)
         SELECT username, now() + interval '30 days' FROM usernames WHERE account_id = $1
         ON CONFLICT (username) DO UPDATE SET until = excluded.until",
    )
    .bind(id)
    .execute(&mut *c)
    .await?;
    sqlx::query("UPDATE reports SET reported_username = NULL WHERE reported_id = $1").bind(id).execute(&mut *c).await?;
    sqlx::query("DELETE FROM accounts WHERE id = $1").bind(id).execute(c).await?;
    Ok(())
}

// Wrapped account root keys -------------------------------------------------

#[derive(Debug, Clone, FromRow)]
pub struct WrapRow {
    pub id: Uuid,
    pub unlocker: String,
    pub credential: Option<String>,
    pub wrapped: Vec<u8>,
}

pub async fn put_wrap(
    c: &mut PgConnection,
    account: Uuid,
    unlocker: &str,
    credential: Option<&str>,
    wrapped: &[u8],
) -> Result<()> {
    sqlx::query(
        "INSERT INTO ark_wraps (id, account_id, unlocker, credential, wrapped) VALUES ($1, $2, $3, $4, $5)
         ON CONFLICT (account_id, unlocker, coalesce(credential, '')) DO UPDATE SET wrapped = excluded.wrapped",
    )
    .bind(Uuid::now_v7())
    .bind(account)
    .bind(unlocker)
    .bind(credential)
    .bind(wrapped)
    .execute(c)
    .await?;
    Ok(())
}

pub async fn wraps(c: &mut PgConnection, account: Uuid) -> Result<Vec<WrapRow>> {
    Ok(sqlx::query_as("SELECT id, unlocker, credential, wrapped FROM ark_wraps WHERE account_id = $1 ORDER BY created_at")
        .bind(account)
        .fetch_all(c)
        .await?)
}

pub async fn delete_wrap(c: &mut PgConnection, account: Uuid, unlocker: &str, credential: Option<&str>) -> Result<()> {
    sqlx::query("DELETE FROM ark_wraps WHERE account_id = $1 AND unlocker = $2 AND coalesce(credential, '') = coalesce($3, '')")
        .bind(account)
        .bind(unlocker)
        .bind(credential)
        .execute(c)
        .await?;
    Ok(())
}

// Usernames -------------------------------------------------------------------

pub enum ClaimUsername {
    Ok,
    Taken,
    CoolingDown,
}

/// Sets (or changes) an account's username. The old one goes into cooldown.
pub async fn set_username(c: &mut PgConnection, account: Uuid, username: &str) -> Result<ClaimUsername> {
    let cooling: Option<(Ts,)> = sqlx::query_as("SELECT until FROM username_cooldowns WHERE username = $1 AND until > now()")
        .bind(username)
        .fetch_optional(&mut *c)
        .await?;
    if cooling.is_some() {
        return Ok(ClaimUsername::CoolingDown);
    }
    let existing: Option<(Uuid,)> = sqlx::query_as("SELECT account_id FROM usernames WHERE username = $1")
        .bind(username)
        .fetch_optional(&mut *c)
        .await?;
    match existing {
        Some((owner,)) if owner == account => return Ok(ClaimUsername::Ok),
        Some(_) => return Ok(ClaimUsername::Taken),
        None => {}
    }
    sqlx::query(
        "INSERT INTO username_cooldowns (username, until)
         SELECT username, now() + interval '30 days' FROM usernames WHERE account_id = $1
         ON CONFLICT (username) DO UPDATE SET until = excluded.until",
    )
    .bind(account)
    .execute(&mut *c)
    .await?;
    sqlx::query("DELETE FROM usernames WHERE account_id = $1").bind(account).execute(&mut *c).await?;
    let r = sqlx::query("INSERT INTO usernames (username, account_id) VALUES ($1, $2) ON CONFLICT DO NOTHING")
        .bind(username)
        .bind(account)
        .execute(c)
        .await?;
    Ok(if r.rows_affected() == 1 { ClaimUsername::Ok } else { ClaimUsername::Taken })
}

pub async fn username_of(c: &mut PgConnection, account: Uuid) -> Result<Option<String>> {
    Ok(sqlx::query_scalar("SELECT username FROM usernames WHERE account_id = $1")
        .bind(account)
        .fetch_optional(c)
        .await?)
}

/// Exact-match lookup. Banned accounts are invisible.
pub async fn by_username(c: &mut PgConnection, username: &str) -> Result<Option<AccountRow>> {
    Ok(sqlx::query_as(
        "SELECT a.* FROM accounts a JOIN usernames u ON u.account_id = a.id
         WHERE u.username = $1 AND a.banned_at IS NULL",
    )
    .bind(username)
    .fetch_optional(c)
    .await?)
}

// Blocks & notices -------------------------------------------------------------

pub async fn block(c: &mut PgConnection, blocker: Uuid, blocked: Uuid) -> Result<()> {
    sqlx::query("INSERT INTO blocks (blocker_id, blocked_id) VALUES ($1, $2) ON CONFLICT DO NOTHING")
        .bind(blocker)
        .bind(blocked)
        .execute(&mut *c)
        .await?;
    // Blocking also withdraws any pending requests between the two.
    sqlx::query(
        "UPDATE context_requests SET status = 'cancelled', responded_at = now()
         WHERE status = 'pending' AND ((from_id = $1 AND to_id = $2) OR (from_id = $2 AND to_id = $1))",
    )
    .bind(blocker)
    .bind(blocked)
    .execute(c)
    .await?;
    Ok(())
}

pub async fn unblock(c: &mut PgConnection, blocker: Uuid, blocked: Uuid) -> Result<()> {
    sqlx::query("DELETE FROM blocks WHERE blocker_id = $1 AND blocked_id = $2")
        .bind(blocker)
        .bind(blocked)
        .execute(c)
        .await?;
    Ok(())
}

/// True if either account blocked the other.
pub async fn blocked_between(c: &mut PgConnection, a: Uuid, b: Uuid) -> Result<bool> {
    Ok(sqlx::query_scalar(
        "SELECT EXISTS (SELECT 1 FROM blocks WHERE (blocker_id = $1 AND blocked_id = $2) OR (blocker_id = $2 AND blocked_id = $1))",
    )
    .bind(a)
    .bind(b)
    .fetch_one(c)
    .await?)
}

pub async fn blocked_usernames(c: &mut PgConnection, blocker: Uuid) -> Result<Vec<String>> {
    Ok(sqlx::query_scalar(
        "SELECT u.username FROM blocks b JOIN usernames u ON u.account_id = b.blocked_id WHERE b.blocker_id = $1 ORDER BY u.username",
    )
    .bind(blocker)
    .fetch_all(c)
    .await?)
}

#[derive(Debug, Clone, FromRow)]
pub struct NoticeRow {
    pub id: Uuid,
    pub kind: String,
    pub created_at: Ts,
}

pub async fn notices(c: &mut PgConnection, account: Uuid) -> Result<Vec<NoticeRow>> {
    Ok(sqlx::query_as("SELECT id, kind, created_at FROM notices WHERE account_id = $1 ORDER BY created_at")
        .bind(account)
        .fetch_all(c)
        .await?)
}

pub async fn dismiss_notice(c: &mut PgConnection, account: Uuid, id: Uuid) -> Result<()> {
    sqlx::query("DELETE FROM notices WHERE account_id = $1 AND id = $2").bind(account).bind(id).execute(c).await?;
    Ok(())
}
