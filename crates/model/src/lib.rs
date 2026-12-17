//! Domain model for hi puppy!
//!
//! Everything in here is pure: no IO, no crypto, no database. The server and
//! the e2e tests share these types, and the schedule engine in [`schedule`] is
//! the single source of truth for how periods, goals and points work.

pub mod ids;
pub mod payloads;
pub mod rules;
pub mod schedule;
pub mod username;

pub use ids::*;
pub use rules::*;
pub use schedule::*;
pub use username::*;

use serde::{Deserialize, Serialize};

/// Which side of a context someone is on.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Role {
    Dom,
    Sub,
}

impl Role {
    pub fn other(self) -> Role {
        match self {
            Role::Dom => Role::Sub,
            Role::Sub => Role::Dom,
        }
    }

    pub fn as_str(self) -> &'static str {
        match self {
            Role::Dom => "dom",
            Role::Sub => "sub",
        }
    }

    pub fn parse(s: &str) -> Option<Role> {
        match s {
            "dom" => Some(Role::Dom),
            "sub" => Some(Role::Sub),
            _ => None,
        }
    }
}

/// Lifecycle of a context (a dom/sub relationship).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ContextStatus {
    Active,
    Paused,
    Ended,
}

impl ContextStatus {
    pub fn as_str(self) -> &'static str {
        match self {
            ContextStatus::Active => "active",
            ContextStatus::Paused => "paused",
            ContextStatus::Ended => "ended",
        }
    }
    pub fn parse(s: &str) -> Option<Self> {
        Some(match s {
            "active" => Self::Active,
            "paused" => Self::Paused,
            "ended" => Self::Ended,
            _ => return None,
        })
    }
}

/// Lifecycle of a request to start a context.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RequestStatus {
    Pending,
    Accepted,
    Denied,
    Cancelled,
}

impl RequestStatus {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Pending => "pending",
            Self::Accepted => "accepted",
            Self::Denied => "denied",
            Self::Cancelled => "cancelled",
        }
    }
    pub fn parse(s: &str) -> Option<Self> {
        Some(match s {
            "pending" => Self::Pending,
            "accepted" => Self::Accepted,
            "denied" => Self::Denied,
            "cancelled" => Self::Cancelled,
            _ => return None,
        })
    }
}

/// Why a ledger entry exists. Ledger entries are append-only; a balance is
/// always the sum of its context's entries.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum LedgerReason {
    Completion,
    PeriodSuccess,
    PeriodFail,
    Redemption,
    /// Reverses a completion the dom voided.
    Void,
    /// Refund of a redemption the dom declined.
    Refund,
    /// A dom gave or took points by hand.
    Manual,
}

impl LedgerReason {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Completion => "completion",
            Self::PeriodSuccess => "period_success",
            Self::PeriodFail => "period_fail",
            Self::Redemption => "redemption",
            Self::Void => "void",
            Self::Refund => "refund",
            Self::Manual => "manual",
        }
    }
    pub fn parse(s: &str) -> Option<Self> {
        Some(match s {
            "completion" => Self::Completion,
            "period_success" => Self::PeriodSuccess,
            "period_fail" => Self::PeriodFail,
            "redemption" => Self::Redemption,
            "void" => Self::Void,
            "refund" => Self::Refund,
            "manual" => Self::Manual,
            _ => return None,
        })
    }
}

/// Lifecycle of a reward redemption.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RedemptionStatus {
    /// The sub spent points; the dom hasn't handed it over yet.
    Claimed,
    /// The dom marked it delivered.
    Fulfilled,
    /// The dom declined it and the points went back.
    Declined,
}

impl RedemptionStatus {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Claimed => "claimed",
            Self::Fulfilled => "fulfilled",
            Self::Declined => "declined",
        }
    }
    pub fn parse(s: &str) -> Option<Self> {
        Some(match s {
            "claimed" => Self::Claimed,
            "fulfilled" => Self::Fulfilled,
            "declined" => Self::Declined,
            _ => return None,
        })
    }
}
