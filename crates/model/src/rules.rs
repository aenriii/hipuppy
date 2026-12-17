//! The plaintext, server-enforced half of an action or reward. Titles,
//! descriptions and anything else with words in it lives in an encrypted
//! payload (see [`crate::payloads`]); the numbers live here so the server can
//! keep an honest ledger and close periods while everyone is asleep.

use serde::{Deserialize, Serialize};
use thiserror::Error;

use crate::schedule::{Goal, Period};

/// Points are plain integers. Keeping them bounded keeps the arithmetic
/// boring: no single delta can move more than this.
pub const MAX_POINT_DELTA: i32 = 100_000;
pub const MAX_GOAL_COUNT: u32 = 1_000;
pub const MAX_REWARD_COST: i64 = 10_000_000;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "snake_case")]
pub enum ProofRequirement {
    #[default]
    None,
    Optional,
    Required,
}

impl ProofRequirement {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::None => "none",
            Self::Optional => "optional",
            Self::Required => "required",
        }
    }
    pub fn parse(s: &str) -> Option<Self> {
        Some(match s {
            "none" => Self::None,
            "optional" => Self::Optional,
            "required" => Self::Required,
            _ => return None,
        })
    }
}

/// Who is allowed to log a completion.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "snake_case")]
pub enum Marker {
    /// Only the sub says they did it (the usual case).
    #[default]
    Sub,
    /// Only the dom marks it done ("I'll be the judge of that").
    Dom,
    /// Either of them.
    Either,
}

impl Marker {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Sub => "sub",
            Self::Dom => "dom",
            Self::Either => "either",
        }
    }
    pub fn parse(s: &str) -> Option<Self> {
        Some(match s {
            "sub" => Self::Sub,
            "dom" => Self::Dom,
            "either" => Self::Either,
            _ => return None,
        })
    }
}

/// Everything the server needs to know about an action.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ActionRule {
    pub period: Period,
    pub goal: Goal,
    /// Applied every time it's done. Can be negative ("-1 per sweet").
    pub per_completion: i32,
    /// Applied when a period closes and the goal was met.
    pub period_success: i32,
    /// Applied when a period closes and the goal was missed.
    pub period_fail: i32,
    /// Hard cap on completions per period; further claims are refused.
    pub cap_per_period: Option<u32>,
    pub proof: ProofRequirement,
    pub marker: Marker,
}

#[derive(Debug, Error, PartialEq, Eq)]
pub enum RuleError {
    #[error("a goal needs a period to measure against")]
    GoalWithoutPeriod,
    #[error("period bonuses need a goal to judge")]
    BonusWithoutGoal,
    #[error("point change is too large")]
    DeltaTooLarge,
    #[error("goal count is out of range")]
    GoalOutOfRange,
    #[error("cap must be at least 1 and no smaller than an at-least goal")]
    BadCap,
    #[error("every-n-days needs n between 2 and 366")]
    BadInterval,
    #[error("reward cost must be positive")]
    BadCost,
    #[error("reward limit must be at least 1")]
    BadLimit,
}

impl ActionRule {
    pub fn validate(&self) -> Result<(), RuleError> {
        for d in [self.per_completion, self.period_success, self.period_fail] {
            if d.unsigned_abs() > MAX_POINT_DELTA as u32 {
                return Err(RuleError::DeltaTooLarge);
            }
        }
        if let Period::EveryNDays { n, .. } = self.period {
            if !(2..=366).contains(&n) {
                return Err(RuleError::BadInterval);
            }
        }
        match self.goal {
            Goal::None => {
                if self.period_success != 0 || self.period_fail != 0 {
                    return Err(RuleError::BonusWithoutGoal);
                }
            }
            Goal::AtLeast(n) | Goal::AtMost(n) => {
                if self.period == Period::None {
                    return Err(RuleError::GoalWithoutPeriod);
                }
                // at_most(0) is a legit "never do this"; at_least(0) is meaningless.
                let min = if matches!(self.goal, Goal::AtLeast(_)) { 1 } else { 0 };
                if n < min || n > MAX_GOAL_COUNT {
                    return Err(RuleError::GoalOutOfRange);
                }
            }
        }
        if let Some(cap) = self.cap_per_period {
            if cap == 0 || cap > MAX_GOAL_COUNT {
                return Err(RuleError::BadCap);
            }
            if let Goal::AtLeast(n) = self.goal {
                if cap < n {
                    return Err(RuleError::BadCap);
                }
            }
        }
        Ok(())
    }
}

/// Everything the server needs to know about a reward.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RewardRule {
    pub cost: i64,
    /// How many times it can ever be claimed. `None` = unlimited.
    pub max_claims: Option<u32>,
}

impl RewardRule {
    pub fn validate(&self) -> Result<(), RuleError> {
        if self.cost <= 0 || self.cost > MAX_REWARD_COST {
            return Err(RuleError::BadCost);
        }
        if self.max_claims == Some(0) {
            return Err(RuleError::BadLimit);
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn shower() -> ActionRule {
        ActionRule {
            period: Period::Weekly { week_start: crate::schedule::WeekStart::Monday },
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
    fn shower_rule_is_valid() {
        assert_eq!(shower().validate(), Ok(()));
    }

    #[test]
    fn goal_needs_period() {
        let mut r = shower();
        r.period = Period::None;
        assert_eq!(r.validate(), Err(RuleError::GoalWithoutPeriod));
    }

    #[test]
    fn bonus_needs_goal() {
        let mut r = shower();
        r.goal = Goal::None;
        assert_eq!(r.validate(), Err(RuleError::BonusWithoutGoal));
    }

    #[test]
    fn cap_below_goal_is_rejected() {
        let mut r = shower();
        r.cap_per_period = Some(2);
        assert_eq!(r.validate(), Err(RuleError::BadCap));
    }

    #[test]
    fn at_most_zero_is_fine() {
        let mut r = shower();
        r.goal = Goal::AtMost(0);
        assert_eq!(r.validate(), Ok(()));
    }

    #[test]
    fn reward_validation() {
        assert!(RewardRule { cost: 0, max_claims: None }.validate().is_err());
        assert!(RewardRule { cost: 5, max_claims: Some(0) }.validate().is_err());
        assert!(RewardRule { cost: 5, max_claims: Some(1) }.validate().is_ok());
    }
}
