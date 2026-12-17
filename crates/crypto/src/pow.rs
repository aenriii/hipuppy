//! A mild proof-of-work for passkey-only signups, so bots pay a few CPU
//! seconds per account and humans barely notice.
//!
//! The server issues a stateless challenge: `expires (u64 BE) || difficulty
//! (u8) || random[16] || hmac[32]`. The client finds a nonce such that
//! `SHA-256("hipuppy-pow" || challenge || nonce BE)` has at least
//! `difficulty` leading zero bits.

use hmac::{Hmac, Mac};
use rand_core::RngCore;
use sha2::{Digest, Sha256};

use crate::{CryptoError, Result, b64};

const BODY: usize = 8 + 1 + 16;
const LEN: usize = BODY + 32;

fn mac(key: &[u8], body: &[u8]) -> [u8; 32] {
    let mut m = Hmac::<Sha256>::new_from_slice(key).expect("hmac takes any key length");
    m.update(b"hipuppy-pow-challenge");
    m.update(body);
    m.finalize().into_bytes().into()
}

/// Server: mint a challenge valid until `expires_unix`.
pub fn issue(server_key: &[u8], difficulty: u8, expires_unix: u64) -> String {
    let mut c = Vec::with_capacity(LEN);
    c.extend_from_slice(&expires_unix.to_be_bytes());
    c.push(difficulty);
    let mut r = [0u8; 16];
    rand_core::OsRng.fill_bytes(&mut r);
    c.extend_from_slice(&r);
    let tag = mac(server_key, &c);
    c.extend_from_slice(&tag);
    b64::encode(c)
}

fn leading_zero_bits(h: &[u8]) -> u32 {
    let mut n = 0;
    for b in h {
        if *b == 0 {
            n += 8;
        } else {
            n += b.leading_zeros();
            break;
        }
    }
    n
}

fn hash(challenge: &[u8], nonce: u64) -> [u8; 32] {
    let mut h = Sha256::new();
    h.update(b"hipuppy-pow");
    h.update(challenge);
    h.update(nonce.to_be_bytes());
    h.finalize().into()
}

/// Client: grind until a nonce works.
pub fn solve(challenge: &str) -> Result<u64> {
    let c = b64::decode(challenge)?;
    if c.len() != LEN {
        return Err(CryptoError::Malformed);
    }
    let difficulty = u32::from(c[8]);
    (0u64..).find(|n| leading_zero_bits(&hash(&c, *n)) >= difficulty).ok_or(CryptoError::Pow)
}

/// Server: check a solution. The caller must also make sure each challenge
/// is only redeemed once (the api crate keeps a short-lived used-set).
pub fn verify(server_key: &[u8], challenge: &str, nonce: u64, now_unix: u64) -> Result<()> {
    let c = b64::decode(challenge).map_err(|_| CryptoError::Pow)?;
    if c.len() != LEN {
        return Err(CryptoError::Pow);
    }
    let expected = mac(server_key, &c[..BODY]);
    if !bool::from(subtle::ConstantTimeEq::ct_eq(&expected[..], &c[BODY..])) {
        return Err(CryptoError::Pow);
    }
    let expires = u64::from_be_bytes(c[..8].try_into().expect("8 bytes"));
    if now_unix > expires {
        return Err(CryptoError::Pow);
    }
    if leading_zero_bits(&hash(&c, nonce)) < u32::from(c[8]) {
        return Err(CryptoError::Pow);
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn solve_and_verify() {
        let key = b"server secret";
        let c = issue(key, 12, 2_000_000_000);
        let n = solve(&c).unwrap();
        assert!(verify(key, &c, n, 1_900_000_000).is_ok());
        assert!(verify(key, &c, n, 2_000_000_001).is_err(), "expired");
        assert!(verify(b"other key", &c, n, 1_900_000_000).is_err(), "forged");
    }

    #[test]
    fn tampered_difficulty_is_rejected() {
        let key = b"k";
        let c = issue(key, 20, 2_000_000_000);
        let mut raw = b64::decode(&c).unwrap();
        raw[8] = 1;
        let easy = b64::encode(&raw);
        let n = solve(&easy).unwrap();
        assert!(verify(key, &easy, n, 0).is_err());
    }
}
