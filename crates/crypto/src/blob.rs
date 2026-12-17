//! Proof images and avatars travel through the blob relay as padded,
//! encrypted blobs. The server sees only a size bucket.
//!
//! Plaintext layout before encryption: `len: u64 BE || data || zero padding`,
//! padded so the sealed blob is exactly one of [`BUCKETS`] long.

use crate::aead::{self, Aad};
use crate::{CryptoError, Result, Secret32};

/// Allowed sealed sizes. Anything bigger than the last bucket is refused.
pub const BUCKETS: [usize; 5] = [64 << 10, 256 << 10, 1 << 20, 4 << 20, 10 << 20];

const HEADER: usize = 8;

/// The largest plaintext that fits in the biggest bucket.
pub const MAX_PLAINTEXT: usize = BUCKETS[BUCKETS.len() - 1] - aead::OVERHEAD - HEADER;

pub fn bucket_for(plaintext_len: usize) -> Option<usize> {
    BUCKETS.iter().copied().find(|b| plaintext_len + HEADER + aead::OVERHEAD <= *b)
}

pub fn is_bucket_size(n: usize) -> bool {
    BUCKETS.contains(&n)
}

fn aad() -> Aad {
    Aad::new("blob")
}

/// Encrypts `data` under a fresh key. Returns `(key, sealed)`.
pub fn seal(data: &[u8]) -> Result<(Secret32, Vec<u8>)> {
    let bucket = bucket_for(data.len()).ok_or(CryptoError::Malformed)?;
    let mut pt = zeroize::Zeroizing::new(Vec::with_capacity(bucket - aead::OVERHEAD));
    pt.extend_from_slice(&(data.len() as u64).to_be_bytes());
    pt.extend_from_slice(data);
    pt.resize(bucket - aead::OVERHEAD, 0);
    let key = Secret32::random();
    let sealed = aead::seal(key.as_bytes(), &pt, aad().bytes());
    debug_assert_eq!(sealed.len(), bucket);
    Ok((key, sealed))
}

pub fn open(key: &[u8; 32], sealed: &[u8]) -> Result<Vec<u8>> {
    let pt = zeroize::Zeroizing::new(aead::open(key, sealed, aad().bytes())?);
    if pt.len() < HEADER {
        return Err(CryptoError::Malformed);
    }
    let len = u64::from_be_bytes(pt[..HEADER].try_into().expect("8 bytes")) as usize;
    if len > pt.len() - HEADER {
        return Err(CryptoError::Malformed);
    }
    Ok(pt[HEADER..HEADER + len].to_vec())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sizes_land_in_buckets() {
        for n in [0, 1, 1000, 65_000, 300_000, 3_000_000, MAX_PLAINTEXT] {
            let data = vec![0xAB; n];
            let (k, sealed) = seal(&data).unwrap();
            assert!(is_bucket_size(sealed.len()), "{n} -> {}", sealed.len());
            assert_eq!(open(k.as_bytes(), &sealed).unwrap(), data);
        }
    }

    #[test]
    fn too_big_is_refused() {
        assert!(seal(&vec![0; MAX_PLAINTEXT + 1]).is_err());
    }

    #[test]
    fn wrong_key_fails() {
        let (_, sealed) = seal(b"meow").unwrap();
        assert!(open(&[0; 32], &sealed).is_err());
    }
}
