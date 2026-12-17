//! XChaCha20-Poly1305 with a version byte and random 192-bit nonces.
//!
//! Format: `0x01 || nonce[24] || ciphertext+tag`.
//!
//! Every caller supplies associated data that names *what* the ciphertext is
//! (see [`Aad`]), so a malicious server can't swap one ciphertext for another
//! (an action's title for a reward's, say) without decryption failing.

use chacha20poly1305::aead::{Aead, KeyInit, Payload};
use chacha20poly1305::{XChaCha20Poly1305, XNonce};
use rand_core::RngCore;

use crate::{CryptoError, Result};

const VERSION: u8 = 1;
const NONCE_LEN: usize = 24;
pub const OVERHEAD: usize = 1 + NONCE_LEN + 16;

pub fn seal(key: &[u8; 32], plaintext: &[u8], aad: &[u8]) -> Vec<u8> {
    let cipher = XChaCha20Poly1305::new(key.into());
    let mut nonce = [0u8; NONCE_LEN];
    rand_core::OsRng.fill_bytes(&mut nonce);
    let ct = cipher
        .encrypt(XNonce::from_slice(&nonce), Payload { msg: plaintext, aad })
        .expect("encryption with a valid key cannot fail");
    let mut out = Vec::with_capacity(OVERHEAD + plaintext.len());
    out.push(VERSION);
    out.extend_from_slice(&nonce);
    out.extend_from_slice(&ct);
    out
}

pub fn open(key: &[u8; 32], sealed: &[u8], aad: &[u8]) -> Result<Vec<u8>> {
    if sealed.len() < OVERHEAD {
        return Err(CryptoError::Malformed);
    }
    if sealed[0] != VERSION {
        return Err(CryptoError::Version);
    }
    let cipher = XChaCha20Poly1305::new(key.into());
    cipher
        .decrypt(XNonce::from_slice(&sealed[1..1 + NONCE_LEN]), Payload { msg: &sealed[1 + NONCE_LEN..], aad })
        .map_err(|_| CryptoError::Decrypt)
}

/// Builds associated data: `"hipuppy" 0x00 kind 0x00 part 0x00 part ...`.
/// Parts are usually ids (context id, entity id) and a field name.
pub struct Aad(Vec<u8>);

impl Aad {
    pub fn new(kind: &str) -> Self {
        let mut v = b"hipuppy\0".to_vec();
        v.extend_from_slice(kind.as_bytes());
        Aad(v)
    }

    pub fn with(mut self, part: impl AsRef<[u8]>) -> Self {
        self.0.push(0);
        // Length-prefix each part so ("ab","c") and ("a","bc") never collide.
        let part = part.as_ref();
        self.0.extend_from_slice(&(part.len() as u32).to_be_bytes());
        self.0.extend_from_slice(part);
        self
    }

    pub fn bytes(&self) -> &[u8] {
        &self.0
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn round_trip() {
        let k = [7u8; 32];
        let aad = Aad::new("test").with("a");
        let ct = seal(&k, b"good puppy", aad.bytes());
        assert_eq!(open(&k, &ct, aad.bytes()).unwrap(), b"good puppy");
    }

    #[test]
    fn wrong_aad_fails() {
        let k = [7u8; 32];
        let ct = seal(&k, b"x", Aad::new("action").with("1").bytes());
        assert_eq!(open(&k, &ct, Aad::new("reward").with("1").bytes()), Err(CryptoError::Decrypt));
    }

    #[test]
    fn aad_parts_are_unambiguous() {
        assert_ne!(Aad::new("k").with("ab").with("c").bytes(), Aad::new("k").with("a").with("bc").bytes());
    }

    #[test]
    fn tamper_fails() {
        let k = [1u8; 32];
        let mut ct = seal(&k, b"hello", b"");
        let n = ct.len() - 1;
        ct[n] ^= 1;
        assert_eq!(open(&k, &ct, b""), Err(CryptoError::Decrypt));
    }

    #[test]
    fn wrong_key_fails() {
        let ct = seal(&[1u8; 32], b"hello", b"");
        assert_eq!(open(&[2u8; 32], &ct, b""), Err(CryptoError::Decrypt));
    }

    #[test]
    fn nonces_differ() {
        let k = [1u8; 32];
        assert_ne!(seal(&k, b"same", b""), seal(&k, b"same", b""));
    }

    #[test]
    fn short_and_versioned() {
        assert_eq!(open(&[0; 32], &[1, 2, 3], b""), Err(CryptoError::Malformed));
        let mut ct = seal(&[0; 32], b"", b"");
        ct[0] = 9;
        assert_eq!(open(&[0; 32], &ct, b""), Err(CryptoError::Version));
    }
}
