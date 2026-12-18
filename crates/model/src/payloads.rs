//! Shapes of the *encrypted* payloads. The server never sees these; clients
//! serialize them to JSON, encrypt them with the context key (or their account
//! key, for profiles) and upload the ciphertext. They live here so every
//! client and the docs agree on one schema. Every payload carries a `v` so we
//! can evolve them without breaking old ciphertexts.
//!
//! Unknown fields must be ignored by readers, and all fields beyond `v` are
//! optional-with-defaults wherever that makes sense.

use serde::{Deserialize, Serialize};

/// What someone's inner animal is. Drives icons and the points emoji.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(tag = "kind", content = "custom", rename_all = "snake_case")]
pub enum Species {
    #[default]
    Puppy,
    Kitty,
    Bunny,
    Fox,
    Wolf,
    Mouse,
    Pony,
    Dragon,
    /// Anything else, named by the person.
    Custom(String),
}

/// An account's own profile, encrypted to the account. Shared with partners
/// by re-encrypting into each context (see [`ContextMeta`]).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, Default)]
pub struct Profile {
    pub v: u32,
    #[serde(default)]
    pub display_name: Option<String>,
    #[serde(default)]
    pub pronouns: Option<String>,
    #[serde(default)]
    pub species: Species,
    #[serde(default)]
    pub bio: Option<String>,
    #[serde(default)]
    pub avatar: Option<BlobRef>,
}

/// The shared, encrypted settings of a context. Either party can propose
/// changes; the dom owns the flavour text, the sub owns their limits.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, Default)]
pub struct ContextMeta {
    pub v: u32,
    /// What points are called here. Defaults to "puppy points" in the UI.
    #[serde(default)]
    pub points_name: Option<String>,
    /// Singular form ("bone" for "bones"); falls back to `points_name`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub points_name_one: Option<String>,
    /// Emoji or short glyph shown next to points ("🦴").
    #[serde(default)]
    pub points_glyph: Option<String>,
    /// What the dom calls the sub ("puppy", "kitten", a name...).
    #[serde(default)]
    pub pet_name: Option<String>,
    /// What the sub calls the dom ("owner", "handler", "miss"...).
    #[serde(default)]
    pub dom_title: Option<String>,
    /// Shown after every claim. `{pet}` is replaced with the pet name.
    /// Defaults to "good {pet}!".
    #[serde(default)]
    pub praise: Option<String>,
    #[serde(default)]
    pub sub_species: Species,
    #[serde(default)]
    pub dom_profile: Option<Profile>,
    #[serde(default)]
    pub sub_profile: Option<Profile>,
}

/// The sub's hard limits. Written by the sub; the dom acknowledges a
/// specific revision so changes never slip by unnoticed.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, Default)]
pub struct Limits {
    pub v: u32,
    #[serde(default)]
    pub hard: Vec<String>,
    #[serde(default)]
    pub soft: Vec<String>,
    #[serde(default)]
    pub notes: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, Default)]
pub struct ActionBody {
    pub v: u32,
    pub title: String,
    #[serde(default)]
    pub description: Option<String>,
    /// Icon name from the generic icon set (see docs/entities.md).
    #[serde(default)]
    pub icon: Option<String>,
    /// Local reminder times ("08:30"), scheduled on-device only.
    #[serde(default)]
    pub reminders: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, Default)]
pub struct RewardBody {
    pub v: u32,
    pub title: String,
    #[serde(default)]
    pub description: Option<String>,
    #[serde(default)]
    pub icon: Option<String>,
}

/// A pointer to an encrypted image in the blob relay, plus the key to open
/// it. Only ever stored inside another encrypted payload.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct BlobRef {
    /// Base64url blob capability id.
    pub id: String,
    /// Base64url 32-byte key.
    pub key: String,
    /// Base64url delete token, so the uploader can remove it early.
    #[serde(default)]
    pub delete_token: Option<String>,
    pub mime: String,
    /// Real (unpadded) plaintext length.
    pub len: u64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, Default)]
pub struct CompletionBody {
    pub v: u32,
    #[serde(default)]
    pub note: Option<String>,
    #[serde(default)]
    pub proof: Vec<BlobRef>,
}

/// The reason a dom gives when voiding a claim or declining a redemption.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, Default)]
pub struct ReasonBody {
    pub v: u32,
    #[serde(default)]
    pub reason: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, Default)]
pub struct RedemptionBody {
    pub v: u32,
    #[serde(default)]
    pub note: Option<String>,
}

/// How someone is feeling, for the aftercare check-in.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Mood {
    Great,
    Good,
    Okay,
    Wobbly,
    NeedCare,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct CheckInBody {
    pub v: u32,
    pub mood: Mood,
    #[serde(default)]
    pub note: Option<String>,
}

/// The first message of a context request, sealed to the recipient.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, Default)]
pub struct RequestBody {
    pub v: u32,
    #[serde(default)]
    pub message: Option<String>,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn unknown_fields_are_ignored_and_defaults_fill_in() {
        let m: ContextMeta = serde_json::from_str(r#"{"v":1,"pet_name":"bun","from_the_future":true}"#).unwrap();
        assert_eq!(m.pet_name.as_deref(), Some("bun"));
        assert_eq!(m.sub_species, Species::Puppy);
    }

    #[test]
    fn custom_species_round_trips() {
        let s = Species::Custom("axolotl".into());
        let j = serde_json::to_string(&s).unwrap();
        assert_eq!(j, r#"{"kind":"custom","custom":"axolotl"}"#);
        assert_eq!(serde_json::from_str::<Species>(&j).unwrap(), s);
        assert_eq!(serde_json::to_string(&Species::Fox).unwrap(), r#"{"kind":"fox"}"#);
    }
}
