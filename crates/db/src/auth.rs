//! Credentials, sessions and short-lived ceremony state.

use sqlx::{FromRow, PgConnection};
use uuid::Uuid;

use crate::{Result, Ts};

// Email + password -------------------------------------------------------------

#[derive(Debug, Clone, FromRow)]
pub struct PasswordLoginRow {
    pub account_id: Uuid,
    pub opaque_record: Vec<u8>,
    pub totp_sealed: Vec<u8>,
    pub totp_last_step: i64,
}

pub async fn create_password_login(
    c: &mut PgConnection,
    account: Uuid,
    email_index: &[u8],
    opaque_record: &[u8],
    totp_sealed: &[u8],
) -> Result<()> {
    sqlx::query("INSERT INTO password_logins (account_id, email_index, opaque_record, totp_sealed) VALUES ($1, $2, $3, $4)")
        .bind(account)
        .bind(email_index)
        .bind(opaque_record)
        .bind(totp_sealed)
        .execute(c)
        .await?;
    Ok(())
}

pub async fn password_login_by_email(c: &mut PgConnection, email_index: &[u8]) -> Result<Option<PasswordLoginRow>> {
    Ok(sqlx::query_as(
        "SELECT p.account_id, p.opaque_record, p.totp_sealed, p.totp_last_step
         FROM password_logins p JOIN accounts a ON a.id = p.account_id
         WHERE p.email_index = $1 AND a.banned_at IS NULL",
    )
    .bind(email_index)
    .fetch_optional(c)
    .await?)
}

pub async fn password_login_of(c: &mut PgConnection, account: Uuid) -> Result<Option<PasswordLoginRow>> {
    Ok(sqlx::query_as("SELECT account_id, opaque_record, totp_sealed, totp_last_step FROM password_logins WHERE account_id = $1")
        .bind(account)
        .fetch_optional(c)
        .await?)
}

pub async fn email_index_taken(c: &mut PgConnection, email_index: &[u8]) -> Result<bool> {
    Ok(sqlx::query_scalar("SELECT EXISTS (SELECT 1 FROM password_logins WHERE email_index = $1)")
        .bind(email_index)
        .fetch_one(c)
        .await?)
}

/// Records a used TOTP step; returns false if this step (or a later one) was
/// already used, which blocks code replay.
pub async fn consume_totp_step(c: &mut PgConnection, account: Uuid, step: i64) -> Result<bool> {
    let r = sqlx::query("UPDATE password_logins SET totp_last_step = $2 WHERE account_id = $1 AND totp_last_step < $2")
        .bind(account)
        .bind(step)
        .execute(c)
        .await?;
    Ok(r.rows_affected() == 1)
}

pub async fn replace_password(c: &mut PgConnection, account: Uuid, opaque_record: &[u8]) -> Result<bool> {
    let r = sqlx::query("UPDATE password_logins SET opaque_record = $2 WHERE account_id = $1")
        .bind(account)
        .bind(opaque_record)
        .execute(c)
        .await?;
    Ok(r.rows_affected() == 1)
}

// Passkeys -----------------------------------------------------------------------

#[derive(Debug, Clone, FromRow)]
pub struct PasskeyRow {
    pub id: Uuid,
    pub account_id: Uuid,
    pub credential_id: Vec<u8>,
    pub passkey: serde_json::Value,
    pub created_at: Ts,
    pub last_used_at: Option<Ts>,
}

pub async fn add_passkey(c: &mut PgConnection, account: Uuid, credential_id: &[u8], passkey: &serde_json::Value) -> Result<Uuid> {
    let id = Uuid::now_v7();
    sqlx::query("INSERT INTO passkeys (id, account_id, credential_id, passkey) VALUES ($1, $2, $3, $4)")
        .bind(id)
        .bind(account)
        .bind(credential_id)
        .bind(passkey)
        .execute(c)
        .await?;
    Ok(id)
}

pub async fn passkeys_of(c: &mut PgConnection, account: Uuid) -> Result<Vec<PasskeyRow>> {
    Ok(sqlx::query_as("SELECT * FROM passkeys WHERE account_id = $1 ORDER BY created_at")
        .bind(account)
        .fetch_all(c)
        .await?)
}

pub async fn update_passkey(c: &mut PgConnection, credential_id: &[u8], passkey: &serde_json::Value) -> Result<()> {
    sqlx::query("UPDATE passkeys SET passkey = $2, last_used_at = now() WHERE credential_id = $1")
        .bind(credential_id)
        .bind(passkey)
        .execute(c)
        .await?;
    Ok(())
}

pub async fn delete_passkey(c: &mut PgConnection, account: Uuid, id: Uuid) -> Result<Option<Vec<u8>>> {
    Ok(sqlx::query_scalar("DELETE FROM passkeys WHERE account_id = $1 AND id = $2 RETURNING credential_id")
        .bind(account)
        .bind(id)
        .fetch_optional(c)
        .await?)
}

// OAuth --------------------------------------------------------------------------

pub async fn link_oauth(c: &mut PgConnection, account: Uuid, provider: &str, subject_index: &[u8]) -> Result<()> {
    sqlx::query("INSERT INTO oauth_identities (provider, subject_index, account_id) VALUES ($1, $2, $3)")
        .bind(provider)
        .bind(subject_index)
        .bind(account)
        .execute(c)
        .await?;
    Ok(())
}

pub async fn account_by_oauth(c: &mut PgConnection, provider: &str, subject_index: &[u8]) -> Result<Option<Uuid>> {
    Ok(sqlx::query_scalar(
        "SELECT o.account_id FROM oauth_identities o JOIN accounts a ON a.id = o.account_id
         WHERE o.provider = $1 AND o.subject_index = $2 AND a.banned_at IS NULL",
    )
    .bind(provider)
    .bind(subject_index)
    .fetch_optional(c)
    .await?)
}

pub async fn oauth_providers_of(c: &mut PgConnection, account: Uuid) -> Result<Vec<String>> {
    Ok(sqlx::query_scalar("SELECT provider FROM oauth_identities WHERE account_id = $1 ORDER BY provider")
        .bind(account)
        .fetch_all(c)
        .await?)
}

pub async fn unlink_oauth(c: &mut PgConnection, account: Uuid, provider: &str) -> Result<()> {
    sqlx::query("DELETE FROM oauth_identities WHERE account_id = $1 AND provider = $2")
        .bind(account)
        .bind(provider)
        .execute(c)
        .await?;
    Ok(())
}

/// How many ways an account can still sign in. Removing the last one is refused.
pub async fn login_method_count(c: &mut PgConnection, account: Uuid) -> Result<i64> {
    Ok(sqlx::query_scalar(
        "SELECT (SELECT count(*) FROM password_logins WHERE account_id = $1)
              + (SELECT count(*) FROM passkeys WHERE account_id = $1)
              + (SELECT count(*) FROM oauth_identities WHERE account_id = $1)",
    )
    .bind(account)
    .fetch_one(c)
    .await?)
}

// Sessions -------------------------------------------------------------------------

#[derive(Debug, Clone, FromRow)]
pub struct SessionRow {
    pub id: Uuid,
    pub account_id: Uuid,
    pub platform: String,
    pub access_expires: Ts,
    pub refresh_expires: Ts,
    pub created_at: Ts,
    pub last_seen_at: Ts,
}

pub struct NewTokens<'a> {
    pub access_hash: &'a [u8],
    pub access_expires: Ts,
    pub refresh_hash: &'a [u8],
    pub refresh_expires: Ts,
}

pub async fn create_session(c: &mut PgConnection, account: Uuid, platform: &str, t: NewTokens<'_>) -> Result<Uuid> {
    let id = Uuid::now_v7();
    sqlx::query(
        "INSERT INTO sessions (id, account_id, platform, access_hash, access_expires, refresh_hash, refresh_expires)
         VALUES ($1, $2, $3, $4, $5, $6, $7)",
    )
    .bind(id)
    .bind(account)
    .bind(platform)
    .bind(t.access_hash)
    .bind(t.access_expires)
    .bind(t.refresh_hash)
    .bind(t.refresh_expires)
    .execute(c)
    .await?;
    Ok(id)
}

/// Looks up a live session by access-token hash and bumps last-seen (at most
/// once a minute, to keep writes down).
pub async fn session_by_access(c: &mut PgConnection, access_hash: &[u8]) -> Result<Option<SessionRow>> {
    Ok(sqlx::query_as(
        "WITH s AS (
             SELECT s.* FROM sessions s JOIN accounts a ON a.id = s.account_id
             WHERE s.access_hash = $1 AND s.access_expires > now() AND a.banned_at IS NULL
         ), touch AS (
             UPDATE sessions SET last_seen_at = now()
             WHERE id IN (SELECT id FROM s) AND last_seen_at < now() - interval '1 minute'
         )
         SELECT id, account_id, platform, access_expires, refresh_expires, created_at, last_seen_at FROM s",
    )
    .bind(access_hash)
    .fetch_optional(c)
    .await?)
}

pub enum Refresh {
    Rotated { session: Uuid, account: Uuid },
    /// The token was already used once: someone copied it. The session is gone.
    Reused,
    Invalid,
}

pub async fn rotate_refresh(c: &mut PgConnection, refresh_hash: &[u8], t: NewTokens<'_>) -> Result<Refresh> {
    let spent: Option<(Uuid,)> = sqlx::query_as("SELECT session_id FROM spent_refresh_tokens WHERE hash = $1")
        .bind(refresh_hash)
        .fetch_optional(&mut *c)
        .await?;
    if let Some((session,)) = spent {
        sqlx::query("DELETE FROM sessions WHERE id = $1").bind(session).execute(&mut *c).await?;
        return Ok(Refresh::Reused);
    }
    let row: Option<(Uuid, Uuid)> = sqlx::query_as(
        "SELECT s.id, s.account_id FROM sessions s JOIN accounts a ON a.id = s.account_id
         WHERE s.refresh_hash = $1 AND s.refresh_expires > now() AND a.banned_at IS NULL
         FOR UPDATE OF s",
    )
    .bind(refresh_hash)
    .fetch_optional(&mut *c)
    .await?;
    let Some((session, account)) = row else {
        return Ok(Refresh::Invalid);
    };
    sqlx::query("INSERT INTO spent_refresh_tokens (hash, session_id) VALUES ($1, $2)")
        .bind(refresh_hash)
        .bind(session)
        .execute(&mut *c)
        .await?;
    sqlx::query(
        "UPDATE sessions SET access_hash = $2, access_expires = $3, refresh_hash = $4, refresh_expires = $5, last_seen_at = now()
         WHERE id = $1",
    )
    .bind(session)
    .bind(t.access_hash)
    .bind(t.access_expires)
    .bind(t.refresh_hash)
    .bind(t.refresh_expires)
    .execute(c)
    .await?;
    Ok(Refresh::Rotated { session, account })
}

pub async fn sessions_of(c: &mut PgConnection, account: Uuid) -> Result<Vec<SessionRow>> {
    Ok(sqlx::query_as(
        "SELECT id, account_id, platform, access_expires, refresh_expires, created_at, last_seen_at
         FROM sessions WHERE account_id = $1 ORDER BY last_seen_at DESC",
    )
    .bind(account)
    .fetch_all(c)
    .await?)
}

pub async fn delete_session(c: &mut PgConnection, account: Uuid, id: Uuid) -> Result<bool> {
    let r = sqlx::query("DELETE FROM sessions WHERE account_id = $1 AND id = $2").bind(account).bind(id).execute(c).await?;
    Ok(r.rows_affected() == 1)
}

pub async fn delete_other_sessions(c: &mut PgConnection, account: Uuid, keep: Uuid) -> Result<()> {
    sqlx::query("DELETE FROM sessions WHERE account_id = $1 AND id <> $2").bind(account).bind(keep).execute(c).await?;
    Ok(())
}

// Ceremonies ---------------------------------------------------------------------------

pub async fn put_ceremony(c: &mut PgConnection, kind: &str, state: &[u8], ttl_secs: i64) -> Result<Uuid> {
    let id = Uuid::new_v4();
    sqlx::query("INSERT INTO ceremonies (id, kind, state, expires_at) VALUES ($1, $2, $3, now() + make_interval(secs => $4))")
        .bind(id)
        .bind(kind)
        .bind(state)
        .bind(ttl_secs as f64)
        .execute(c)
        .await?;
    Ok(id)
}

/// Takes (and deletes) a ceremony. Each ceremony can be finished once.
pub async fn take_ceremony(c: &mut PgConnection, id: Uuid, kind: &str) -> Result<Option<Vec<u8>>> {
    Ok(sqlx::query_scalar("DELETE FROM ceremonies WHERE id = $1 AND kind = $2 AND expires_at > now() RETURNING state")
        .bind(id)
        .bind(kind)
        .fetch_optional(c)
        .await?)
}

/// Marks a PoW challenge spent. False if it was already spent.
pub async fn spend_pow(c: &mut PgConnection, challenge_hash: &[u8], expires_unix: i64) -> Result<bool> {
    let r = sqlx::query("INSERT INTO pow_spent (challenge_hash, expires_at) VALUES ($1, to_timestamp($2)) ON CONFLICT DO NOTHING")
        .bind(challenge_hash)
        .bind(expires_unix as f64)
        .execute(c)
        .await?;
    Ok(r.rows_affected() == 1)
}

/// Housekeeping: drops expired ceremonies, spent PoW, stale refresh records
/// and expired sessions.
pub async fn sweep(c: &mut PgConnection) -> Result<()> {
    sqlx::query("DELETE FROM ceremonies WHERE expires_at < now()").execute(&mut *c).await?;
    sqlx::query("DELETE FROM pow_spent WHERE expires_at < now()").execute(&mut *c).await?;
    sqlx::query("DELETE FROM sessions WHERE refresh_expires < now()").execute(&mut *c).await?;
    sqlx::query("DELETE FROM username_cooldowns WHERE until < now()").execute(&mut *c).await?;
    sqlx::query("DELETE FROM blob_tickets WHERE expires_at < now()").execute(&mut *c).await?;
    sqlx::query("DELETE FROM blob_quota WHERE day < current_date - 2").execute(&mut *c).await?;
    sqlx::query("DELETE FROM admin_sessions WHERE expires_at < now()").execute(c).await?;
    Ok(())
}
