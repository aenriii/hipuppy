//! Reports. The server can't see anything inside a context, so a report
//! carries only what the reporter chooses to share, sealed to the
//! moderation key (whose private half lives with moderators, not here).

use axum::Json;
use axum::extract::State;
use hipuppy_db::{accounts, safety};
use serde::{Deserialize, Serialize};

use crate::auth::Authed;
use crate::error::{ApiError, ApiResult};
use crate::state::AppState;
use crate::wire::{B64, OK, Ok};

pub const CATEGORIES: &[&str] = &["harassment", "underage", "non_consensual", "spam", "impersonation", "illegal", "other"];
pub const MAX_EVIDENCE: usize = 64 * 1024;

#[derive(Deserialize)]
pub struct ReportIn {
    #[serde(default)]
    username: Option<String>,
    category: String,
    /// Sealed box (purpose `"report"`) to the moderation key.
    #[serde(default)]
    sealed_evidence: Option<B64>,
}

pub async fn create(State(s): State<AppState>, a: Authed, Json(r): Json<ReportIn>) -> ApiResult<Json<Ok>> {
    if !CATEGORIES.contains(&r.category.as_str()) {
        return Err(ApiError::bad("bad_category", "unknown report category"));
    }
    if r.sealed_evidence.as_ref().is_some_and(|e| e.len() > MAX_EVIDENCE) {
        return Err(ApiError::TooLarge);
    }
    let mut c = s.conn().await?;
    if safety::reports_today(&mut c, a.account).await? >= 20 {
        return Err(ApiError::TooMany);
    }
    let (reported, uname) = match &r.username {
        Some(u) => {
            let u = hipuppy_model::Username::parse(u).map_err(|_| ApiError::NotFound)?;
            let acc = accounts::by_username(&mut c, u.as_str()).await?.ok_or(ApiError::NotFound)?;
            (Some(acc.id), Some(u.as_str().to_owned()))
        }
        None => (None, None),
    };
    safety::create_report(
        &mut c,
        safety::NewReport {
            reporter: a.account,
            reported,
            reported_username: uname.as_deref(),
            category: &r.category,
            sealed_evidence: r.sealed_evidence.as_deref(),
        },
    )
    .await?;
    Ok(Json(OK))
}

#[derive(Serialize)]
pub struct KeyOut {
    key: Option<String>,
}

pub async fn moderation_key(State(s): State<AppState>) -> Json<KeyOut> {
    Json(KeyOut { key: s.config.moderation_key.clone() })
}
