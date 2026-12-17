//! Recovery codes: 160 random bits shown once at signup as 8 groups of 4
//! Crockford base32 characters (`7KQ2-M9XD-...`). They unwrap the account
//! root key when every device and other unlocker is gone. With 160 bits of
//! entropy no stretching is needed.

use rand_core::RngCore;

use crate::{CryptoError, Result};

const ALPHABET: &[u8; 32] = b"0123456789ABCDEFGHJKMNPQRSTVWXYZ";
const BYTES: usize = 20;

pub struct RecoveryCode(zeroize::Zeroizing<[u8; BYTES]>);

impl RecoveryCode {
    pub fn generate() -> Self {
        let mut b = [0u8; BYTES];
        rand_core::OsRng.fill_bytes(&mut b);
        RecoveryCode(zeroize::Zeroizing::new(b))
    }

    /// The secret fed to the recovery unlocker.
    pub fn secret(&self) -> &[u8] {
        &self.0[..]
    }

    /// The Ed25519 key that proves possession of this code to the server.
    /// The server stores only [`RecoveryCode::auth_public`].
    pub fn auth_key(&self) -> ed25519_dalek::SigningKey {
        let seed = crate::derive(self.secret(), "recovery-auth");
        ed25519_dalek::SigningKey::from_bytes(seed.as_bytes())
    }

    /// Base64url public half of [`RecoveryCode::auth_key`].
    pub fn auth_public(&self) -> String {
        crate::b64::encode(self.auth_key().verifying_key().to_bytes())
    }

    /// Signs a server login challenge.
    pub fn sign_challenge(&self, challenge: &[u8]) -> [u8; 64] {
        use ed25519_dalek::Signer;
        self.auth_key().sign(&challenge_message(challenge)).to_bytes()
    }

    /// Human form: 32 chars in groups of 4.
    pub fn display(&self) -> String {
        let mut bits: u64 = 0;
        let mut nbits = 0;
        let mut chars = Vec::with_capacity(32);
        for byte in self.0.iter() {
            bits = (bits << 8) | u64::from(*byte);
            nbits += 8;
            while nbits >= 5 {
                nbits -= 5;
                chars.push(ALPHABET[((bits >> nbits) & 31) as usize]);
            }
        }
        chars
            .chunks(4)
            .map(|c| std::str::from_utf8(c).expect("ascii"))
            .collect::<Vec<_>>()
            .join("-")
    }

    /// Lenient parse: ignores case, spaces and dashes; reads O as 0, I and L
    /// as 1 (Crockford's rules), so typos from handwriting still work.
    pub fn parse(s: &str) -> Result<Self> {
        let mut bits: u64 = 0;
        let mut nbits = 0;
        let mut out = Vec::with_capacity(BYTES);
        let mut count = 0;
        for ch in s.chars() {
            let c = match ch.to_ascii_uppercase() {
                ' ' | '-' => continue,
                'O' => '0',
                'I' | 'L' => '1',
                c => c,
            };
            let v = ALPHABET.iter().position(|a| *a as char == c).ok_or(CryptoError::Malformed)?;
            count += 1;
            bits = (bits << 5) | v as u64;
            nbits += 5;
            if nbits >= 8 {
                nbits -= 8;
                out.push(((bits >> nbits) & 0xFF) as u8);
            }
        }
        if count != 32 || out.len() != BYTES {
            return Err(CryptoError::Malformed);
        }
        let mut b = [0u8; BYTES];
        b.copy_from_slice(&out);
        out.iter_mut().for_each(|x| *x = 0);
        Ok(RecoveryCode(zeroize::Zeroizing::new(b)))
    }
}

fn challenge_message(challenge: &[u8]) -> Vec<u8> {
    crate::aead::Aad::new("recovery-login").with(challenge).bytes().to_vec()
}

/// Server side: checks a recovery login signature against the stored public key.
pub fn verify_challenge(public_b64: &str, challenge: &[u8], signature: &[u8]) -> Result<()> {
    let vk = ed25519_dalek::VerifyingKey::from_bytes(&crate::b64::decode32(public_b64)?).map_err(|_| CryptoError::Malformed)?;
    let sig = ed25519_dalek::Signature::from_slice(signature).map_err(|_| CryptoError::Malformed)?;
    vk.verify_strict(&challenge_message(challenge), &sig).map_err(|_| CryptoError::Signature)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn display_parse_round_trip() {
        for _ in 0..50 {
            let c = RecoveryCode::generate();
            let s = c.display();
            assert_eq!(s.len(), 32 + 7);
            assert_eq!(RecoveryCode::parse(&s).unwrap().secret(), c.secret());
            let sloppy = s.to_lowercase().replace('-', " ").replace('0', "o").replace('1', "l");
            assert_eq!(RecoveryCode::parse(&sloppy).unwrap().secret(), c.secret());
        }
    }

    #[test]
    fn challenge_signing() {
        let c = RecoveryCode::generate();
        let sig = c.sign_challenge(b"nonce");
        assert!(verify_challenge(&c.auth_public(), b"nonce", &sig).is_ok());
        assert!(verify_challenge(&c.auth_public(), b"other", &sig).is_err());
        assert!(verify_challenge(&RecoveryCode::generate().auth_public(), b"nonce", &sig).is_err());
    }

    #[test]
    fn rejects_wrong_length_and_chars() {
        assert!(RecoveryCode::parse("ABCD").is_err());
        assert!(RecoveryCode::parse(&"U".repeat(32)).is_err());
    }
}
