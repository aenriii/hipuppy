//! Shared request/response shapes and the base64url byte wrapper.

use hipuppy_crypto::keys::PublicIdentity;
use serde::{Deserialize, Deserializer, Serialize, Serializer};
use uuid::Uuid;

/// Bytes on the wire as unpadded base64url.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct B64(pub Vec<u8>);

impl Serialize for B64 {
    fn serialize<S: Serializer>(&self, s: S) -> Result<S::Ok, S::Error> {
        s.serialize_str(&hipuppy_crypto::b64::encode(&self.0))
    }
}

impl<'de> Deserialize<'de> for B64 {
    fn deserialize<D: Deserializer<'de>>(d: D) -> Result<Self, D::Error> {
        let s = String::deserialize(d)?;
        hipuppy_crypto::b64::decode(&s).map(B64).map_err(|_| serde::de::Error::custom("invalid base64url"))
    }
}

impl From<Vec<u8>> for B64 {
    fn from(v: Vec<u8>) -> Self {
        B64(v)
    }
}

impl std::ops::Deref for B64 {
    type Target = [u8];
    fn deref(&self) -> &[u8] {
        &self.0
    }
}

/// Upper bound for any sealed text payload (titles, notes, meta).
pub const MAX_SEALED: usize = 16 * 1024;

pub fn check_sealed(b: &B64) -> crate::error::ApiResult<()> {
    if b.0.len() > MAX_SEALED {
        return Err(crate::error::ApiError::bad("too_long", "encrypted payload is too large"));
    }
    Ok(())
}

pub fn check_sealed_opt(b: &Option<B64>) -> crate::error::ApiResult<()> {
    b.as_ref().map(check_sealed).transpose().map(|_| ())
}

pub fn ts(t: hipuppy_db::Ts) -> jiff::Timestamp {
    t.to_jiff()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Wrap {
    pub unlocker: hipuppy_crypto::keys::Unlocker,
    #[serde(default)]
    pub credential: Option<String>,
    pub wrapped: B64,
}

/// Everything a device needs to unlock an account.
#[derive(Debug, Clone, Serialize)]
pub struct KeyBundle {
    pub account_id: Uuid,
    pub public_identity: PublicIdentity,
    pub sealed_identity: B64,
    pub wraps: Vec<Wrap>,
}

/// Sent once, at signup, whatever the sign-in method.
#[derive(Debug, Clone, Deserialize)]
pub struct AccountBundle {
    pub username: String,
    pub public_identity: PublicIdentity,
    pub sealed_identity: B64,
    /// Base64url Ed25519 key derived from the recovery code.
    pub recovery_pk: String,
    /// Must include a `recovery` wrap.
    pub wraps: Vec<Wrap>,
    /// The person confirmed they are 18 or older.
    pub age_confirmed: bool,
    pub terms_version: i32,
    #[serde(default)]
    pub platform: Platform,
}

#[derive(Debug, Clone, Copy, Default, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum Platform {
    Android,
    Ios,
    Web,
    #[default]
    Other,
}

impl Platform {
    pub fn as_str(self) -> &'static str {
        match self {
            Platform::Android => "android",
            Platform::Ios => "ios",
            Platform::Web => "web",
            Platform::Other => "other",
        }
    }
}

#[derive(Debug, Clone, Serialize)]
pub struct SessionOut {
    pub access_token: String,
    pub access_expires_at: jiff::Timestamp,
    pub refresh_token: String,
    pub refresh_expires_at: jiff::Timestamp,
    pub session_id: Uuid,
    pub keys: KeyBundle,
}

#[derive(Debug, Clone, Serialize)]
pub struct Ok {
    pub ok: bool,
}

pub const OK: Ok = Ok { ok: true };
