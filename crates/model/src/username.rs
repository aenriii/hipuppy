//! Public @usernames. They are the only thing about an account other people
//! can look up, and only by exact match.

use serde::{Deserialize, Serialize};
use thiserror::Error;

pub const USERNAME_MIN: usize = 3;
pub const USERNAME_MAX: usize = 20;

/// Handles nobody gets, so nobody can pretend to be staff or the app itself.
const RESERVED: &[&str] = &[
    "admin", "administrator", "root", "system", "support", "help", "staff", "mod", "moderator",
    "official", "security", "abuse", "hipuppy", "hi_puppy", "hi.puppy", "puppy", "api", "www",
    "mail", "noreply", "no_reply", "null", "undefined", "anonymous", "everyone", "here", "me",
    "settings", "about", "privacy", "terms", "legal", "login", "signup", "register",
];

#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(try_from = "String", into = "String")]
pub struct Username(String);

#[derive(Debug, Error, PartialEq, Eq)]
pub enum UsernameError {
    #[error("usernames are 3 to 20 characters")]
    Length,
    #[error("usernames use a-z, 0-9, underscores and dots")]
    Charset,
    #[error("usernames start and end with a letter or number")]
    Edges,
    #[error("no two dots or underscores in a row")]
    Doubled,
    #[error("that username is reserved")]
    Reserved,
}

impl Username {
    /// Normalizes (trims a leading `@`, lowercases ASCII) and validates.
    pub fn parse(input: &str) -> Result<Self, UsernameError> {
        let s = input.trim();
        let s = s.strip_prefix('@').unwrap_or(s);
        // Only ASCII is allowed, which also sidesteps confusable lookalikes.
        if !s.is_ascii() {
            return Err(UsernameError::Charset);
        }
        let s = s.to_ascii_lowercase();
        if !(USERNAME_MIN..=USERNAME_MAX).contains(&s.len()) {
            return Err(UsernameError::Length);
        }
        if !s.bytes().all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'_' || b == b'.') {
            return Err(UsernameError::Charset);
        }
        let first = s.as_bytes()[0];
        let last = s.as_bytes()[s.len() - 1];
        if !first.is_ascii_alphanumeric() || !last.is_ascii_alphanumeric() {
            return Err(UsernameError::Edges);
        }
        if s.as_bytes().windows(2).any(|w| matches!(w, [b'.' | b'_', b'.' | b'_'])) {
            return Err(UsernameError::Doubled);
        }
        if RESERVED.contains(&s.as_str()) || s.contains("hipuppy") {
            return Err(UsernameError::Reserved);
        }
        Ok(Username(s))
    }

    pub fn as_str(&self) -> &str {
        &self.0
    }
}

impl TryFrom<String> for Username {
    type Error = UsernameError;
    fn try_from(s: String) -> Result<Self, Self::Error> {
        Username::parse(&s)
    }
}

impl From<Username> for String {
    fn from(u: Username) -> String {
        u.0
    }
}

impl std::fmt::Display for Username {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "@{}", self.0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn accepts_and_normalizes() {
        assert_eq!(Username::parse("@Jane_Doe").unwrap().as_str(), "jane_doe");
        assert_eq!(Username::parse("  kitty.cat9 ").unwrap().as_str(), "kitty.cat9");
        assert!(Username::parse("abc").is_ok());
        assert!(Username::parse("a2345678901234567890").is_ok());
    }

    #[test]
    fn rejects_bad_ones() {
        assert_eq!(Username::parse("ab"), Err(UsernameError::Length));
        assert_eq!(Username::parse("a23456789012345678901"), Err(UsernameError::Length));
        assert_eq!(Username::parse("jané"), Err(UsernameError::Charset));
        assert_eq!(Username::parse("jane-doe"), Err(UsernameError::Charset));
        assert_eq!(Username::parse("_jane"), Err(UsernameError::Edges));
        assert_eq!(Username::parse("jane."), Err(UsernameError::Edges));
        assert_eq!(Username::parse("ja..ne"), Err(UsernameError::Doubled));
        assert_eq!(Username::parse("ja._ne"), Err(UsernameError::Doubled));
        assert_eq!(Username::parse("Admin"), Err(UsernameError::Reserved));
        assert_eq!(Username::parse("real_hipuppy_team"), Err(UsernameError::Reserved));
    }

    #[test]
    fn serde_validates() {
        assert!(serde_json::from_str::<Username>("\"ok_name\"").is_ok());
        assert!(serde_json::from_str::<Username>("\"no\"").is_err());
    }
}
