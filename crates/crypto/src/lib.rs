//! The hi puppy! protocol.
//!
//! This crate is compiled into the server, the Android and iOS apps (through
//! UniFFI) and the web app (through wasm), so there is exactly one
//! implementation of every cryptographic step. See `docs/security/crypto.md`
//! for the prose version.
//!
//! Wire encoding for every byte string that crosses a boundary is unpadded
//! base64url ([`b64`]).
//!
//! ## Key hierarchy
//! ```text
//!  unlockers                     account root key (ARK, 32B random)
//!  ├─ OPAQUE export_key ─┐             │
//!  ├─ passkey PRF output ├─ HKDF → KEK ─┤ wraps
//!  ├─ recovery code ─────┘             ├─ identity seed (32B) → Ed25519 signing + X25519 HPKE keys
//!  └─ device key (Keystore / SE)       └─ profile key (HKDF)
//!
//!  context key (32B random, one per dom/sub context)
//!  └─ HPKE-sealed to each member's X25519 key, signed by the sealer
//! ```

pub mod aead;
pub mod b64;
pub mod blob;
pub mod context;
pub mod fingerprint;
pub mod keys;
pub mod opaque;
pub mod pow;
pub mod recovery;
pub mod sealed_box;

use thiserror::Error;

#[derive(Debug, Error, PartialEq, Eq)]
pub enum CryptoError {
    #[error("decryption failed")]
    Decrypt,
    #[error("malformed input")]
    Malformed,
    #[error("unsupported version")]
    Version,
    #[error("signature verification failed")]
    Signature,
    #[error("opaque protocol error")]
    Opaque,
    #[error("proof of work is invalid or expired")]
    Pow,
}

pub type Result<T> = std::result::Result<T, CryptoError>;

/// A 32-byte secret that wipes itself on drop.
#[derive(Clone, zeroize::Zeroize, zeroize::ZeroizeOnDrop)]
pub struct Secret32(pub [u8; 32]);

impl Secret32 {
    pub fn random() -> Self {
        use rand_core::RngCore;
        let mut b = [0u8; 32];
        rand_core::OsRng.fill_bytes(&mut b);
        Secret32(b)
    }

    pub fn from_slice(s: &[u8]) -> Result<Self> {
        let b: [u8; 32] = s.try_into().map_err(|_| CryptoError::Malformed)?;
        Ok(Secret32(b))
    }

    pub fn as_bytes(&self) -> &[u8; 32] {
        &self.0
    }
}

impl std::fmt::Debug for Secret32 {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("Secret32(<redacted>)")
    }
}

/// HKDF-SHA256 to a 32-byte key with a domain-separating label.
pub fn derive(ikm: &[u8], label: &str) -> Secret32 {
    let hk = hkdf::Hkdf::<sha2::Sha256>::new(Some(b"hi puppy! v1"), ikm);
    let mut out = [0u8; 32];
    hk.expand(label.as_bytes(), &mut out).expect("32 bytes is a valid HKDF length");
    Secret32(out)
}
