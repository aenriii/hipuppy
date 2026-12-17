//! The period engine: which period a moment belongs to, and what happens when
//! a period closes.
//!
//! Periods are computed in the context's time zone on the civil calendar, so
//! "daily" means midnight-to-midnight where the people actually live, DST and
//! all. A period is identified by a stable [`PeriodKey`] string, which the
//! database uses to make closing a period idempotent.

use jiff::civil::{Date, Weekday};
use jiff::tz::TimeZone;
use jiff::{Timestamp, ToSpan};
use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "snake_case")]
pub enum WeekStart {
    #[default]
    Monday,
    Sunday,
    Saturday,
}

impl WeekStart {
    fn weekday(self) -> Weekday {
        match self {
            WeekStart::Monday => Weekday::Monday,
            WeekStart::Sunday => Weekday::Sunday,
            WeekStart::Saturday => Weekday::Saturday,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum Period {
    /// No schedule: do it whenever, as often as allowed.
    #[default]
    None,
    Daily,
    Weekly {
        #[serde(default)]
        week_start: WeekStart,
    },
    Monthly,
    /// Every `n` days counting from `anchor` (a civil date in the context's zone).
    EveryNDays { n: u16, anchor: Date },
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(tag = "kind", content = "count", rename_all = "snake_case")]
pub enum Goal {
    #[default]
    None,
    /// Do it at least this many times per period.
    AtLeast(u32),
    /// Do it no more than this many times per period.
    AtMost(u32),
}

/// A stable name for one period of one action. Examples: `d2026-12-17`,
/// `w2026-12-14`, `m2026-12`, `n2026-12-10`, and `-` for unscheduled actions.
#[derive(Debug, Clone, PartialEq, Eq, Hash, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(transparent)]
pub struct PeriodKey(pub String);

impl PeriodKey {
    pub fn unscheduled() -> Self {
        PeriodKey("-".into())
    }
}

impl std::fmt::Display for PeriodKey {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.0)
    }
}

/// One concrete period: `[start, end)`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Window {
    pub key: PeriodKey,
    pub start: Timestamp,
    pub end: Timestamp,
}

#[derive(Debug, thiserror::Error)]
pub enum ScheduleError {
    #[error("date arithmetic out of range: {0}")]
    Range(#[from] jiff::Error),
}

/// The first civil date of the period containing `date`.
fn period_start_date(period: Period, date: Date) -> Result<Option<Date>, ScheduleError> {
    Ok(Some(match period {
        Period::None => return Ok(None),
        Period::Daily => date,
        Period::Weekly { week_start } => {
            let back = date.weekday().since(week_start.weekday());
            date.checked_sub(i64::from(back).days())?
        }
        Period::Monthly => date.first_of_month(),
        Period::EveryNDays { n, anchor } => {
            let n = i64::from(n.max(1));
            let diff = i64::from(anchor.until(date)?.get_days());
            let offset = diff.rem_euclid(n);
            date.checked_sub(offset.days())?
        }
    }))
}

/// The first civil date *after* the period that starts on `start`.
fn period_end_date(period: Period, start: Date) -> Result<Date, ScheduleError> {
    Ok(match period {
        Period::None => unreachable!("unscheduled periods have no end"),
        Period::Daily => start.checked_add(1.day())?,
        Period::Weekly { .. } => start.checked_add(7.days())?,
        Period::Monthly => start.checked_add(1.month())?,
        Period::EveryNDays { n, .. } => start.checked_add(i64::from(n.max(1)).days())?,
    })
}

fn key_for(period: Period, start: Date) -> PeriodKey {
    PeriodKey(match period {
        Period::None => "-".into(),
        Period::Daily => format!("d{start}"),
        Period::Weekly { .. } => format!("w{start}"),
        Period::Monthly => format!("m{:04}-{:02}", start.year(), start.month()),
        Period::EveryNDays { .. } => format!("n{start}"),
    })
}

/// Start of a civil day in `tz`. If midnight doesn't exist (a DST gap at
/// midnight, which some zones do have) jiff picks the first instant that does.
fn day_start(date: Date, tz: &TimeZone) -> Result<Timestamp, ScheduleError> {
    Ok(date.to_zoned(tz.clone())?.timestamp())
}

/// The period that `at` falls in, or `None` for unscheduled actions.
pub fn window_at(period: Period, tz: &TimeZone, at: Timestamp) -> Result<Option<Window>, ScheduleError> {
    let date = at.to_zoned(tz.clone()).date();
    let Some(start) = period_start_date(period, date)? else {
        return Ok(None);
    };
    let end = period_end_date(period, start)?;
    Ok(Some(Window {
        key: key_for(period, start),
        start: day_start(start, tz)?,
        end: day_start(end, tz)?,
    }))
}

/// The period key for `at`; unscheduled actions all share one key.
pub fn key_at(period: Period, tz: &TimeZone, at: Timestamp) -> Result<PeriodKey, ScheduleError> {
    Ok(window_at(period, tz, at)?.map(|w| w.key).unwrap_or_else(PeriodKey::unscheduled))
}

/// Every *complete* period that starts at or after `from` and ends at or
/// before `until`, oldest first, at most `limit` of them. The worker uses this
/// to catch up on periods that closed while it wasn't looking.
pub fn closed_windows(
    period: Period,
    tz: &TimeZone,
    from: Timestamp,
    until: Timestamp,
    limit: usize,
) -> Result<Vec<Window>, ScheduleError> {
    let mut out = Vec::new();
    let Some(mut w) = window_at(period, tz, from)? else {
        return Ok(out);
    };
    // A period that was already running at `from` is partial; skip it.
    if w.start < from {
        match window_at(period, tz, w.end)? {
            Some(next) => w = next,
            None => return Ok(out),
        }
    }
    while w.end <= until && out.len() < limit {
        let next_at = w.end;
        out.push(w);
        w = match window_at(period, tz, next_at)? {
            Some(next) => next,
            None => break,
        };
    }
    Ok(out)
}

/// How a closed period went.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Outcome {
    Success,
    Fail,
    /// No goal, nothing to judge.
    Neutral,
}

impl Outcome {
    pub fn as_str(self) -> &'static str {
        match self {
            Outcome::Success => "success",
            Outcome::Fail => "fail",
            Outcome::Neutral => "neutral",
        }
    }
}

pub fn judge(goal: Goal, count: u32) -> Outcome {
    match goal {
        Goal::None => Outcome::Neutral,
        Goal::AtLeast(n) => {
            if count >= n {
                Outcome::Success
            } else {
                Outcome::Fail
            }
        }
        Goal::AtMost(n) => {
            if count <= n {
                Outcome::Success
            } else {
                Outcome::Fail
            }
        }
    }
}

/// Points awarded when a period closes.
pub fn close_delta(rule: &crate::ActionRule, count: u32) -> (Outcome, i32) {
    let outcome = judge(rule.goal, count);
    let delta = match outcome {
        Outcome::Success => rule.period_success,
        Outcome::Fail => rule.period_fail,
        Outcome::Neutral => 0,
    };
    (outcome, delta)
}

/// Whether one more completion is allowed given how many already landed in
/// this period.
pub fn may_complete(rule: &crate::ActionRule, count_so_far: u32) -> bool {
    rule.cap_per_period.is_none_or(|cap| count_so_far < cap)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{ActionRule, Marker, ProofRequirement};
    use proptest::prelude::*;

    fn tz(name: &str) -> TimeZone {
        TimeZone::get(name).unwrap()
    }

    fn ts(s: &str) -> Timestamp {
        s.parse().unwrap()
    }

    #[test]
    fn daily_window_respects_zone() {
        let ny = tz("America/New_York");
        // 03:30 UTC on the 18th is still the 17th in New York.
        let w = window_at(Period::Daily, &ny, ts("2026-12-18T03:30:00Z")).unwrap().unwrap();
        assert_eq!(w.key.0, "d2026-12-17");
        assert_eq!(w.start, ts("2026-12-17T05:00:00Z"));
        assert_eq!(w.end, ts("2026-12-18T05:00:00Z"));
    }

    #[test]
    fn weekly_window_monday_start() {
        let utc = TimeZone::UTC;
        // 2026-12-17 is a Thursday.
        let w = window_at(Period::Weekly { week_start: WeekStart::Monday }, &utc, ts("2026-12-17T12:00:00Z"))
            .unwrap()
            .unwrap();
        assert_eq!(w.key.0, "w2026-12-14");
        assert_eq!(w.end, ts("2026-12-21T00:00:00Z"));
    }

    #[test]
    fn weekly_window_sunday_start() {
        let utc = TimeZone::UTC;
        let w = window_at(Period::Weekly { week_start: WeekStart::Sunday }, &utc, ts("2026-12-17T12:00:00Z"))
            .unwrap()
            .unwrap();
        assert_eq!(w.key.0, "w2026-12-13");
        // A Sunday belongs to the week starting that Sunday.
        let w = window_at(Period::Weekly { week_start: WeekStart::Sunday }, &utc, ts("2026-12-20T00:00:00Z"))
            .unwrap()
            .unwrap();
        assert_eq!(w.key.0, "w2026-12-20");
    }

    #[test]
    fn monthly_window_handles_february() {
        let utc = TimeZone::UTC;
        let w = window_at(Period::Monthly, &utc, ts("2028-02-29T23:59:59Z")).unwrap().unwrap();
        assert_eq!(w.key.0, "m2028-02");
        assert_eq!(w.start, ts("2028-02-01T00:00:00Z"));
        assert_eq!(w.end, ts("2028-03-01T00:00:00Z"));
    }

    #[test]
    fn every_n_days_before_anchor() {
        let utc = TimeZone::UTC;
        let p = Period::EveryNDays { n: 3, anchor: "2026-12-10".parse().unwrap() };
        let w = window_at(p, &utc, ts("2026-12-09T10:00:00Z")).unwrap().unwrap();
        assert_eq!(w.key.0, "n2026-12-07");
        let w = window_at(p, &utc, ts("2026-12-12T10:00:00Z")).unwrap().unwrap();
        assert_eq!(w.key.0, "n2026-12-10");
        let w = window_at(p, &utc, ts("2026-12-13T00:00:00Z")).unwrap().unwrap();
        assert_eq!(w.key.0, "n2026-12-13");
    }

    #[test]
    fn dst_spring_forward_day_is_23_hours() {
        let ny = tz("America/New_York");
        let w = window_at(Period::Daily, &ny, ts("2027-03-14T12:00:00Z")).unwrap().unwrap();
        assert_eq!(w.end.as_second() - w.start.as_second(), 23 * 3600);
    }

    #[test]
    fn dst_fall_back_day_is_25_hours() {
        let ny = tz("America/New_York");
        let w = window_at(Period::Daily, &ny, ts("2026-11-01T12:00:00Z")).unwrap().unwrap();
        assert_eq!(w.end.as_second() - w.start.as_second(), 25 * 3600);
    }

    #[test]
    fn unscheduled_has_no_window() {
        assert!(window_at(Period::None, &TimeZone::UTC, Timestamp::now()).unwrap().is_none());
        assert_eq!(key_at(Period::None, &TimeZone::UTC, Timestamp::now()).unwrap(), PeriodKey::unscheduled());
    }

    #[test]
    fn closed_windows_skips_partial_first_period() {
        let utc = TimeZone::UTC;
        let ws = closed_windows(
            Period::Daily,
            &utc,
            ts("2026-12-10T10:00:00Z"),
            ts("2026-12-13T01:00:00Z"),
            100,
        )
        .unwrap();
        let keys: Vec<_> = ws.iter().map(|w| w.key.0.as_str()).collect();
        assert_eq!(keys, ["d2026-12-11", "d2026-12-12"]);
    }

    #[test]
    fn closed_windows_includes_period_starting_exactly_at_from() {
        let utc = TimeZone::UTC;
        let ws = closed_windows(Period::Daily, &utc, ts("2026-12-10T00:00:00Z"), ts("2026-12-11T00:00:00Z"), 100)
            .unwrap();
        assert_eq!(ws.len(), 1);
        assert_eq!(ws[0].key.0, "d2026-12-10");
    }

    #[test]
    fn closed_windows_respects_limit() {
        let utc = TimeZone::UTC;
        let ws = closed_windows(Period::Daily, &utc, ts("2026-01-01T00:00:00Z"), ts("2026-12-01T00:00:00Z"), 5)
            .unwrap();
        assert_eq!(ws.len(), 5);
    }

    fn shower() -> ActionRule {
        ActionRule {
            period: Period::Weekly { week_start: WeekStart::Monday },
            goal: Goal::AtLeast(3),
            per_completion: 2,
            period_success: 0,
            period_fail: -3,
            cap_per_period: None,
            proof: ProofRequirement::None,
            marker: Marker::Sub,
        }
    }

    #[test]
    fn shower_thrice_a_week() {
        let r = shower();
        assert_eq!(close_delta(&r, 0), (Outcome::Fail, -3));
        assert_eq!(close_delta(&r, 2), (Outcome::Fail, -3));
        assert_eq!(close_delta(&r, 3), (Outcome::Success, 0));
        assert_eq!(close_delta(&r, 7), (Outcome::Success, 0));
    }

    #[test]
    fn at_most_goal() {
        let mut r = shower();
        r.goal = Goal::AtMost(2);
        r.period_success = 5;
        assert_eq!(close_delta(&r, 0), (Outcome::Success, 5));
        assert_eq!(close_delta(&r, 2), (Outcome::Success, 5));
        assert_eq!(close_delta(&r, 3), (Outcome::Fail, -3));
    }

    #[test]
    fn cap_limits_completions() {
        let mut r = shower();
        r.cap_per_period = Some(4);
        assert!(may_complete(&r, 3));
        assert!(!may_complete(&r, 4));
        r.cap_per_period = None;
        assert!(may_complete(&r, 10_000));
    }

    fn any_period() -> impl Strategy<Value = Period> {
        prop_oneof![
            Just(Period::Daily),
            Just(Period::Weekly { week_start: WeekStart::Monday }),
            Just(Period::Weekly { week_start: WeekStart::Sunday }),
            Just(Period::Weekly { week_start: WeekStart::Saturday }),
            Just(Period::Monthly),
            (2u16..60, 0i64..4000).prop_map(|(n, d)| Period::EveryNDays {
                n,
                anchor: Date::constant(2020, 1, 1).checked_add(d.days()).unwrap(),
            }),
        ]
    }

    fn any_zone() -> impl Strategy<Value = TimeZone> {
        prop_oneof![
            Just("UTC"),
            Just("America/New_York"),
            Just("America/Indiana/Indianapolis"),
            Just("Europe/Berlin"),
            Just("Australia/Lord_Howe"),
            Just("Pacific/Chatham"),
            Just("America/Santiago"),
            Just("Asia/Kolkata"),
        ]
        .prop_map(|n| TimeZone::get(n).unwrap())
    }

    proptest! {
        #[test]
        fn window_contains_instant(period in any_period(), zone in any_zone(), secs in 1_577_836_800i64..2_524_608_000i64) {
            let at = Timestamp::from_second(secs).unwrap();
            let w = window_at(period, &zone, at).unwrap().unwrap();
            prop_assert!(w.start <= at && at < w.end, "{w:?} does not contain {at}");
        }

        #[test]
        fn windows_tile_without_gaps(period in any_period(), zone in any_zone(), secs in 1_577_836_800i64..2_524_608_000i64) {
            let at = Timestamp::from_second(secs).unwrap();
            let w = window_at(period, &zone, at).unwrap().unwrap();
            let next = window_at(period, &zone, w.end).unwrap().unwrap();
            prop_assert_eq!(next.start, w.end);
            prop_assert_ne!(&next.key, &w.key);
            let just_before = w.end.checked_sub(jiff::SignedDuration::from_nanos(1)).unwrap();
            let same = window_at(period, &zone, just_before).unwrap().unwrap();
            prop_assert_eq!(same.key, w.key);
        }
    }
}
