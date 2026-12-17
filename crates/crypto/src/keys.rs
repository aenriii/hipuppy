//! Account keys: the account root key (ARK), its unlockers, and the identity
//! that every context is sealed to.

use ed25519_dalek::{Signature, Signer, SigningKey, Verifier, VerifyingKey};
use hpke::Serializable;
use hpke::kem::X25519HkdfSha256;
use hpke::Kem as _;
use serde::{Deserialize, Serialize};

use crate::aead::{self, Aad};
use crate::{CryptoError, Result, Secret32, b64, derive};

pub type HpkePublicKey = <X25519HkdfSha256 as hpke::Kem>::PublicKey;
pub type HpkePrivateKey = <X25519HkdfSha256 as hpke::Kem>::PrivateKey;

/// The ways an ARK can be unwrapped. The label is mixed into both the KEK
/// derivation and the associated data, so a wrapped key for one unlocker can
/// never be passed off as another.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Unlocker {
    /// OPAQUE `export_key` from an email+password login.
    Password,
    /// WebAuthn PRF extension output from a passkey.
    Passkey,
    /// The recovery code shown once at signup.
    Recovery,
}

impl Unlocker {
    pub fn as_str(self) -> &'static str {
        match self {
            Unlocker::Password => "password",
            Unlocker::Passkey => "passkey",
            Unlocker::Recovery => "recovery",
        }
    }

    pub fn parse(s: &str) -> Option<Self> {
        Some(match s {
            "password" => Self::Password,
            "passkey" => Self::Passkey,
            "recovery" => Self::Recovery,
            _ => return None,
        })
    }

    fn kek(self, secret: &[u8]) -> Secret32 {
        derive(secret, &format!("ark-wrap/{}", self.as_str()))
    }

    fn aad(self) -> Aad {
        Aad::new("ark").with(self.as_str())
    }
}

/// The account root key. Never leaves a device unwrapped.
#[derive(Clone, Debug)]
pub struct AccountRootKey(Secret32);

impl AccountRootKey {
    pub fn generate() -> Self {
        AccountRootKey(Secret32::random())
    }

    pub fn from_bytes(b: &[u8]) -> Result<Self> {
        Ok(AccountRootKey(Secret32::from_slice(b)?))
    }

    pub fn as_bytes(&self) -> &[u8; 32] {
        self.0.as_bytes()
    }

    /// Wraps this key under an unlocker secret (export key, PRF output,
    /// recovery code bytes).
    pub fn wrap(&self, unlocker: Unlocker, secret: &[u8]) -> Vec<u8> {
        let kek = unlocker.kek(secret);
        aead::seal(kek.as_bytes(), self.0.as_bytes(), unlocker.aad().bytes())
    }

    pub fn unwrap(unlocker: Unlocker, secret: &[u8], wrapped: &[u8]) -> Result<Self> {
        let kek = unlocker.kek(secret);
        let raw = zeroize::Zeroizing::new(aead::open(kek.as_bytes(), wrapped, unlocker.aad().bytes())?);
        Self::from_bytes(&raw)
    }

    /// Encrypts the identity seed for storage on the server.
    pub fn seal_identity(&self, id: &Identity) -> Vec<u8> {
        aead::seal(self.0.as_bytes(), id.seed.as_bytes(), Aad::new("identity").bytes())
    }

    pub fn open_identity(&self, sealed: &[u8]) -> Result<Identity> {
        let seed = zeroize::Zeroizing::new(aead::open(self.0.as_bytes(), sealed, Aad::new("identity").bytes())?);
        Identity::from_seed(Secret32::from_slice(&seed)?)
    }

    /// Key for things only this account reads: its own profile, settings,
    /// drafts.
    pub fn profile_key(&self) -> Secret32 {
        derive(self.0.as_bytes(), "profile")
    }
}

/// An account's long-term identity, derived from a single 32-byte seed.
pub struct Identity {
    seed: Secret32,
    signing: SigningKey,
    hpke_sk: HpkePrivateKey,
    hpke_pk: HpkePublicKey,
}

impl std::fmt::Debug for Identity {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("Identity").field("public", &self.public()).finish_non_exhaustive()
    }
}

impl Identity {
    pub fn generate() -> Self {
        Self::from_seed(Secret32::random()).expect("fresh seeds are always valid")
    }

    pub fn from_seed(seed: Secret32) -> Result<Self> {
        let sign_seed = derive(seed.as_bytes(), "identity/ed25519");
        let signing = SigningKey::from_bytes(sign_seed.as_bytes());
        let hpke_ikm = derive(seed.as_bytes(), "identity/x25519");
        let (hpke_sk, hpke_pk) = X25519HkdfSha256::derive_keypair(hpke_ikm.as_bytes());
        Ok(Identity { seed, signing, hpke_sk, hpke_pk })
    }

    pub fn public(&self) -> PublicIdentity {
        let enc: [u8; 32] = self.hpke_pk.to_bytes().into();
        let sign = self.signing.verifying_key().to_bytes();
        // The signing key vouches for the encryption key, so the pair can't be
        // mixed and matched.
        let binding = self.signing.sign(&binding_message(&enc));
        PublicIdentity {
            sign: b64::encode(sign),
            enc: b64::encode(enc),
            binding: b64::encode(binding.to_bytes()),
        }
    }

    pub fn sign(&self, msg: &[u8]) -> [u8; 64] {
        self.signing.sign(msg).to_bytes()
    }

    pub(crate) fn hpke_private(&self) -> &HpkePrivateKey {
        &self.hpke_sk
    }
}

fn binding_message(enc: &[u8; 32]) -> Vec<u8> {
    Aad::new("identity-binding").with(enc).bytes().to_vec()
}

/// What the server publishes about an account's keys. All base64url.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PublicIdentity {
    /// Ed25519 verifying key.
    pub sign: String,
    /// X25519 HPKE public key.
    pub enc: String,
    /// Ed25519 signature over the encryption key.
    pub binding: String,
}

impl PublicIdentity {
    /// Checks the binding signature and decodes the keys.
    pub fn verify(&self) -> Result<(VerifyingKey, HpkePublicKey)> {
        use hpke::Deserializable;
        let sign = VerifyingKey::from_bytes(&b64::decode32(&self.sign)?).map_err(|_| CryptoError::Malformed)?;
        let enc_bytes = b64::decode32(&self.enc)?;
        let sig = Signature::from_slice(&b64::decode(&self.binding)?).map_err(|_| CryptoError::Malformed)?;
        sign.verify_strict(&binding_message(&enc_bytes), &sig).map_err(|_| CryptoError::Signature)?;
        let enc = HpkePublicKey::from_bytes(&enc_bytes).map_err(|_| CryptoError::Malformed)?;
        Ok((sign, enc))
    }

    pub fn verify_signature(&self, msg: &[u8], sig: &[u8]) -> Result<()> {
        let (vk, _) = self.verify()?;
        let sig = Signature::from_slice(sig).map_err(|_| CryptoError::Malformed)?;
        vk.verify(msg, &sig).map_err(|_| CryptoError::Signature)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ark_wrap_round_trip_per_unlocker() {
        let ark = AccountRootKey::generate();
        for u in [Unlocker::Password, Unlocker::Passkey, Unlocker::Recovery] {
            let w = ark.wrap(u, b"secret");
            assert_eq!(AccountRootKey::unwrap(u, b"secret", &w).unwrap().as_bytes(), ark.as_bytes());
            assert!(AccountRootKey::unwrap(u, b"wrong", &w).is_err());
        }
    }

    #[test]
    fn unlockers_are_not_interchangeable() {
        let ark = AccountRootKey::generate();
        let w = ark.wrap(Unlocker::Password, b"s");
        assert!(AccountRootKey::unwrap(Unlocker::Recovery, b"s", &w).is_err());
    }

    #[test]
    fn identity_is_deterministic_from_seed_and_survives_sealing() {
        let ark = AccountRootKey::generate();
        let id = Identity::generate();
        let sealed = ark.seal_identity(&id);
        let back = ark.open_identity(&sealed).unwrap();
        assert_eq!(id.public(), back.public());
    }

    #[test]
    fn public_identity_binding_verifies_and_detects_swaps() {
        let a = Identity::generate().public();
        let b = Identity::generate().public();
        assert!(a.verify().is_ok());
        let franken = PublicIdentity { sign: a.sign.clone(), enc: b.enc.clone(), binding: a.binding.clone() };
        assert_eq!(franken.verify().unwrap_err(), CryptoError::Signature);
    }

    #[test]
    fn signatures_verify() {
        let id = Identity::generate();
        let sig = id.sign(b"hello");
        assert!(id.public().verify_signature(b"hello", &sig).is_ok());
        assert!(id.public().verify_signature(b"hellp", &sig).is_err());
    }
}
