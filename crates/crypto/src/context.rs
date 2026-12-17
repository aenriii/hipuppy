//! Context keys: one symmetric key per dom/sub context, HPKE-sealed to each
//! member and signed by whoever sealed it, plus helpers to encrypt the
//! context's records with the right associated data.

use hpke::aead::ChaCha20Poly1305;
use hpke::kdf::HkdfSha256;
use hpke::kem::X25519HkdfSha256;
use hpke::{Deserializable, OpModeR, OpModeS, Serializable};
use serde::{Deserialize, Serialize};
use serde::de::DeserializeOwned;

use crate::aead::{self, Aad};
use crate::keys::{Identity, PublicIdentity};
use crate::{CryptoError, Result, Secret32, b64};

type EncappedKey = <X25519HkdfSha256 as hpke::Kem>::EncappedKey;

/// A context's shared key.
#[derive(Clone, Debug)]
pub struct ContextKey(Secret32);

/// A context key sealed to one member. Stored by the server per member.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SealedContextKey {
    /// HPKE encapsulated key, base64url.
    pub enc: String,
    /// HPKE ciphertext of the 32-byte context key, base64url.
    pub ct: String,
    /// Ed25519 signature by the sealer over [`SealedContextKey::signed_bytes`].
    pub sig: String,
}

fn info(context_id: &str, recipient: &PublicIdentity) -> Vec<u8> {
    Aad::new("context-key").with(context_id).with(&recipient.enc).bytes().to_vec()
}

impl SealedContextKey {
    fn signed_bytes(context_id: &str, recipient: &PublicIdentity, enc: &str, ct: &str) -> Vec<u8> {
        Aad::new("context-key-sig").with(context_id).with(&recipient.enc).with(enc).with(ct).bytes().to_vec()
    }
}

impl ContextKey {
    pub fn generate() -> Self {
        ContextKey(Secret32::random())
    }

    pub fn from_bytes(b: &[u8]) -> Result<Self> {
        Ok(ContextKey(Secret32::from_slice(b)?))
    }

    pub fn as_bytes(&self) -> &[u8; 32] {
        self.0.as_bytes()
    }

    /// Seals this key to `recipient`, signed by `sealer`.
    pub fn seal_to(&self, context_id: &str, sealer: &Identity, recipient: &PublicIdentity) -> Result<SealedContextKey> {
        let (_, pk) = recipient.verify()?;
        let info = info(context_id, recipient);
        let (enc, ct) = hpke::single_shot_seal::<ChaCha20Poly1305, HkdfSha256, X25519HkdfSha256, _>(
            &OpModeS::Base,
            &pk,
            &info,
            self.0.as_bytes(),
            b"",
            &mut rand_core::OsRng,
        )
        .map_err(|_| CryptoError::Malformed)?;
        let enc = b64::encode(enc.to_bytes());
        let ct = b64::encode(ct);
        let sig = b64::encode(sealer.sign(&SealedContextKey::signed_bytes(context_id, recipient, &enc, &ct)));
        Ok(SealedContextKey { enc, ct, sig })
    }

    /// Opens a sealed key addressed to `me`, checking that `sealer` (one of
    /// the context's two members, looked up independently) signed it.
    pub fn open(context_id: &str, me: &Identity, sealed: &SealedContextKey, sealer: &PublicIdentity) -> Result<Self> {
        let my_pub = me.public();
        sealer.verify_signature(
            &SealedContextKey::signed_bytes(context_id, &my_pub, &sealed.enc, &sealed.ct),
            &b64::decode(&sealed.sig)?,
        )?;
        let enc = EncappedKey::from_bytes(&b64::decode(&sealed.enc)?).map_err(|_| CryptoError::Malformed)?;
        let pt = zeroize::Zeroizing::new(
            hpke::single_shot_open::<ChaCha20Poly1305, HkdfSha256, X25519HkdfSha256>(
                &OpModeR::Base,
                me.hpke_private(),
                &enc,
                &info(context_id, &my_pub),
                &b64::decode(&sealed.ct)?,
                b"",
            )
            .map_err(|_| CryptoError::Decrypt)?,
        );
        Self::from_bytes(&pt)
    }

    /// Encrypts a record. `kind` names the record type (`action`, `reward`,
    /// `completion`, `meta`...) and `entity_id` the row it belongs to.
    pub fn seal(&self, context_id: &str, kind: &str, entity_id: &str, plaintext: &[u8]) -> Vec<u8> {
        aead::seal(self.0.as_bytes(), plaintext, record_aad(context_id, kind, entity_id).bytes())
    }

    pub fn open_record(&self, context_id: &str, kind: &str, entity_id: &str, sealed: &[u8]) -> Result<Vec<u8>> {
        aead::open(self.0.as_bytes(), sealed, record_aad(context_id, kind, entity_id).bytes())
    }

    /// [`ContextKey::seal`] for anything serde can serialize, as base64url.
    pub fn seal_json<T: Serialize>(&self, context_id: &str, kind: &str, entity_id: &str, value: &T) -> String {
        let json = zeroize::Zeroizing::new(serde_json_vec(value));
        b64::encode(self.seal(context_id, kind, entity_id, &json))
    }

    pub fn open_json<T: DeserializeOwned>(&self, context_id: &str, kind: &str, entity_id: &str, sealed: &str) -> Result<T> {
        let pt = zeroize::Zeroizing::new(self.open_record(context_id, kind, entity_id, &b64::decode(sealed)?)?);
        serde_json_from(&pt)
    }
}

fn record_aad(context_id: &str, kind: &str, entity_id: &str) -> Aad {
    Aad::new("record").with(context_id).with(kind).with(entity_id)
}

// serde_json is only needed for these helpers; keep it behind tiny wrappers so
// the dependency stays obvious.
fn serde_json_vec<T: Serialize>(v: &T) -> Vec<u8> {
    serde_json::to_vec(v).expect("payload types always serialize")
}

fn serde_json_from<T: DeserializeOwned>(b: &[u8]) -> Result<T> {
    serde_json::from_slice(b).map_err(|_| CryptoError::Malformed)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn seal_to_both_members_and_open() {
        let jane = Identity::generate();
        let john = Identity::generate();
        let k = ContextKey::generate();
        let to_jane = k.seal_to("ctx1", &john, &jane.public()).unwrap();
        let to_john = k.seal_to("ctx1", &john, &john.public()).unwrap();
        let a = ContextKey::open("ctx1", &jane, &to_jane, &john.public()).unwrap();
        let b = ContextKey::open("ctx1", &john, &to_john, &john.public()).unwrap();
        assert_eq!(a.as_bytes(), k.as_bytes());
        assert_eq!(b.as_bytes(), k.as_bytes());
    }

    #[test]
    fn wrong_recipient_wrong_context_or_forged_sealer_fails() {
        let jane = Identity::generate();
        let john = Identity::generate();
        let mallory = Identity::generate();
        let k = ContextKey::generate();
        let to_jane = k.seal_to("ctx1", &john, &jane.public()).unwrap();
        assert!(ContextKey::open("ctx1", &mallory, &to_jane, &john.public()).is_err());
        assert!(ContextKey::open("ctx2", &jane, &to_jane, &john.public()).is_err());
        assert_eq!(
            ContextKey::open("ctx1", &jane, &to_jane, &mallory.public()).unwrap_err(),
            CryptoError::Signature
        );
        // A server swapping in its own key, sealed by itself, is caught too.
        let evil = ContextKey::generate().seal_to("ctx1", &mallory, &jane.public()).unwrap();
        assert!(ContextKey::open("ctx1", &jane, &evil, &john.public()).is_err());
    }

    #[test]
    fn records_are_bound_to_their_slot() {
        let k = ContextKey::generate();
        let ct = k.seal_json("c", "action", "a1", &"shower");
        assert_eq!(k.open_json::<String>("c", "action", "a1", &ct).unwrap(), "shower");
        assert!(k.open_json::<String>("c", "reward", "a1", &ct).is_err());
        assert!(k.open_json::<String>("c", "action", "a2", &ct).is_err());
        assert!(k.open_json::<String>("d", "action", "a1", &ct).is_err());
    }
}
