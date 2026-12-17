//! Reports, the admin audit log and aggregate stats.

use sqlx::{FromRow, PgConnection};
use uuid::Uuid;

use crate::{Result, Ts};

pub struct NewReport<'a> {
    pub reporter: Uuid,
    pub reported: Option<Uuid>,
    pub reported_username: Option<&'a str>,
    pub category: &'a str,
    pub sealed_evidence: Option<&'a [u8]>,
}

pub async fn create_report(c: &mut PgConnection, r: NewReport<'_>) -> Result<Uuid> {
    let id = Uuid::now_v7();
    sqlx::query(
        "INSERT INTO reports (id, reporter_id, reported_id, reported_username, category, sealed_evidence)
         VALUES ($1, $2, $3, $4, $5, $6)",
    )
    .bind(id)
    .bind(r.reporter)
    .bind(r.reported)
    .bind(r.reported_username)
    .bind(r.category)
    .bind(r.sealed_evidence)
    .execute(c)
    .await?;
    Ok(id)
}

pub async fn reports_today(c: &mut PgConnection, reporter: Uuid) -> Result<i64> {
    Ok(sqlx::query_scalar("SELECT count(*) FROM reports WHERE reporter_id = $1 AND created_at > now() - interval '1 day'")
        .bind(reporter)
        .fetch_one(c)
        .await?)
}

#[derive(Debug, Clone, FromRow)]
pub struct ReportRow {
    pub id: Uuid,
    pub reported_id: Option<Uuid>,
    pub reported_username: Option<String>,
    pub category: String,
    pub sealed_evidence: Option<Vec<u8>>,
    pub status: String,
    pub created_at: Ts,
    pub resolved_at: Option<Ts>,
    pub resolved_by: Option<String>,
    pub reported_banned: Option<bool>,
}

pub async fn reports(c: &mut PgConnection, status: Option<&str>, limit: i64) -> Result<Vec<ReportRow>> {
    Ok(sqlx::query_as(
        "SELECT r.id, r.reported_id, r.reported_username, r.category, r.sealed_evidence, r.status, r.created_at,
                r.resolved_at, r.resolved_by, (a.banned_at IS NOT NULL) AS reported_banned
         FROM reports r LEFT JOIN accounts a ON a.id = r.reported_id
         WHERE ($1::text IS NULL OR r.status = $1) ORDER BY r.created_at LIMIT $2",
    )
    .bind(status)
    .bind(limit)
    .fetch_all(c)
    .await?)
}

pub async fn resolve_report(c: &mut PgConnection, id: Uuid, status: &str, by: &str) -> Result<Option<Option<Uuid>>> {
    Ok(sqlx::query_scalar(
        "UPDATE reports SET status = $2, resolved_by = $3, resolved_at = now() WHERE id = $1 RETURNING reported_id",
    )
    .bind(id)
    .bind(status)
    .bind(by)
    .fetch_optional(c)
    .await?)
}

pub async fn audit(c: &mut PgConnection, admin: &str, action: &str, target: Option<&str>, details: Option<&serde_json::Value>) -> Result<()> {
    sqlx::query("INSERT INTO admin_audit (id, admin_sub, action, target, details) VALUES ($1, $2, $3, $4, $5)")
        .bind(Uuid::now_v7())
        .bind(admin)
        .bind(action)
        .bind(target)
        .bind(details)
        .execute(c)
        .await?;
    Ok(())
}

#[derive(Debug, Clone, FromRow)]
pub struct AuditRow {
    pub id: Uuid,
    pub admin_sub: String,
    pub action: String,
    pub target: Option<String>,
    pub details: Option<serde_json::Value>,
    pub created_at: Ts,
}

pub async fn audit_log(c: &mut PgConnection, limit: i64) -> Result<Vec<AuditRow>> {
    Ok(sqlx::query_as("SELECT * FROM admin_audit ORDER BY created_at DESC LIMIT $1").bind(limit).fetch_all(c).await?)
}

#[derive(Debug, Clone, FromRow, serde::Serialize)]
pub struct Stats {
    pub accounts: i64,
    pub accounts_7d: i64,
    pub contexts: i64,
    pub solo_contexts: i64,
    pub completions_7d: i64,
    pub open_reports: i64,
    pub blobs: i64,
    pub blob_bytes: i64,
}

/// Counts only. Admins get no per-user data.
pub async fn stats(c: &mut PgConnection) -> Result<Stats> {
    Ok(sqlx::query_as(
        "SELECT
            (SELECT count(*) FROM accounts) AS accounts,
            (SELECT count(*) FROM accounts WHERE created_at > now() - interval '7 days') AS accounts_7d,
            (SELECT count(*) FROM contexts) AS contexts,
            (SELECT count(*) FROM contexts WHERE dom_id = sub_id) AS solo_contexts,
            (SELECT count(*) FROM completions WHERE created_at > now() - interval '7 days') AS completions_7d,
            (SELECT count(*) FROM reports WHERE status = 'open') AS open_reports,
            (SELECT count(*) FROM blobs) AS blobs,
            (SELECT coalesce(sum(size), 0)::bigint FROM blobs) AS blob_bytes",
    )
    .fetch_one(c)
    .await?)
}
