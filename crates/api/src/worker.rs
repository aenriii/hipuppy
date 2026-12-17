//! Background work: closing periods (and applying goal bonuses and
//! penalties), plus housekeeping.

use std::time::Duration;

use hipuppy_db::{auth as dbauth, contexts as dbctx, items as db, ledger as dbledger};
use hipuppy_model::{ActionRule, LedgerReason, Outcome, schedule};

use crate::state::AppState;

/// At most this many overdue periods are closed per action per pass, so a
/// long outage can't stall the worker.
const MAX_CATCH_UP: usize = 400;

pub async fn run(s: AppState) {
    let mut tick = tokio::time::interval(Duration::from_secs(60));
    tick.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);
    let mut n: u64 = 0;
    loop {
        tick.tick().await;
        match close_periods(&s, jiff::Timestamp::now()).await {
            Ok(0) => {}
            Ok(closed) => tracing::info!(closed, "closed periods"),
            Err(e) => tracing::error!(error = ?e, "closing periods failed"),
        }
        if n % 60 == 0 {
            if let Err(e) = housekeeping(&s).await {
                tracing::error!(error = ?e, "housekeeping failed");
            }
        }
        n += 1;
    }
}

pub async fn housekeeping(s: &AppState) -> anyhow::Result<()> {
    let mut c = s.pool.acquire().await?;
    dbauth::sweep(&mut c).await?;
    drop(c);
    let gone = crate::routes::blobs::gc(s).await?;
    if gone > 0 {
        tracing::info!(gone, "expired blobs removed");
    }
    Ok(())
}

/// Closes every period that has ended by `now` and hasn't been closed yet.
/// Safe to run concurrently and repeatedly: each (action, period) closes
/// exactly once.
pub async fn close_periods(s: &AppState, now: jiff::Timestamp) -> anyhow::Result<usize> {
    let mut c = s.pool.acquire().await?;
    let due = db::goal_actions(&mut c).await?;
    drop(c);
    let mut closed = 0;
    for a in due {
        let rule: ActionRule = match serde_json::from_value(a.rule.clone()) {
            Ok(r) => r,
            Err(e) => {
                tracing::error!(action = %a.id, error = %e, "unreadable rule");
                continue;
            }
        };
        let tz = match jiff::tz::TimeZone::get(&a.tz) {
            Ok(tz) => tz,
            Err(_) => continue,
        };
        let windows = schedule::closed_windows(rule.period, &tz, a.evaluate_from.to_jiff(), now, MAX_CATCH_UP)?;
        for w in windows {
            let mut tx = s.pool.begin().await?;
            let Some(ctx) = dbctx::lock_context(&mut tx, a.context_id).await? else { break };
            // Any period a pause touched is forgiven: no bonus, no penalty.
            let paused_during = (ctx.status == "paused" && ctx.paused_at.is_some_and(|p| p.to_jiff() < w.end))
                || ctx.resumed_at.is_some_and(|r| r.to_jiff() > w.start)
                || ctx.status == "ended";
            let count = db::count_in_period(&mut tx, a.id, &w.key.0).await?;
            let (outcome_str, delta) = if paused_during {
                ("forgiven", 0)
            } else {
                let (o, d) = schedule::close_delta(&rule, count.try_into().unwrap_or(u32::MAX));
                (o.as_str(), d)
            };
            if db::close_period(&mut tx, a.id, &w.key.0, outcome_str, count as i32, delta).await? && delta != 0 {
                let reason = if outcome_str == Outcome::Success.as_str() { LedgerReason::PeriodSuccess } else { LedgerReason::PeriodFail };
                dbledger::append(
                    &mut tx,
                    dbledger::Entry {
                        context_id: a.context_id,
                        delta: delta.into(),
                        reason: reason.as_str(),
                        ref_id: Some(a.id),
                        sealed_note: None,
                        idempotency_key: Some(&format!("close:{}:{}", a.id, w.key)),
                    },
                )
                .await?;
            }
            db::advance_evaluation(&mut tx, a.id, hipuppy_db::ts(w.end)).await?;
            tx.commit().await?;
            closed += 1;
        }
    }
    Ok(closed)
}
