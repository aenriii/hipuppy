//! One-shot HPKE "sealed boxes": encrypt to someone's X25519 public key with
//! no shared state. Used for the optional message on a context request and
//! for report evidence sent to the moderation key.
//!
//! Format: `0x01 || enc[32] || ciphertext`.

use hpke::aead::ChaCha20Poly1305;
use hpke::kdf::HkdfSha256;
use hpke::kem::X25519HkdfSha256;
use hpke::{Deserializable, OpModeR, OpModeS, Serializable};

use crate::aead::Aad;
use crate::keys::{HpkePrivateKey, HpkePublicKey, Identity};
use crate::{CryptoError, Result, Secret32, b64};

const VERSION: u8 = 1;
const ENC_LEN: usize = 32;

type EncappedKey = <X25519HkdfSha256 as hpke::Kem>::EncappedKey;

fn info(purpose: &str) -> Vec<u8> {
    Aad::new("sealed-box").with(purpose).bytes().to_vec()
}

/// Seals to a raw base64url X25519 public key. `purpose` must match on open
/// (for example `"request"` or `"report"`).
pub fn seal(recipient_enc_b64: &str, purpose: &str, plaintext: &[u8]) -> Result<Vec<u8>> {
    let pk = HpkePublicKey::from_bytes(&b64::decode(recipient_enc_b64)?).map_err(|_| CryptoError::Malformed)?;
    let (enc, ct) = hpke::single_shot_seal::<ChaCha20Poly1305, HkdfSha256, X25519HkdfSha256, _>(
        &OpModeS::Base,
        &pk,
        &info(purpose),
        plaintext,
        b"",
        &mut rand_core::OsRng,
    )
    .map_err(|_| CryptoError::Malformed)?;
    let mut out = Vec::with_capacity(1 + ENC_LEN + ct.len());
    out.push(VERSION);
    out.extend_from_slice(&enc.to_bytes());
    out.extend_from_slice(&ct);
    Ok(out)
}

fn open_with(sk: &HpkePrivateKey, purpose: &str, sealed: &[u8]) -> Result<Vec<u8>> {
    if sealed.len() < 1 + ENC_LEN {
        return Err(CryptoError::Malformed);
    }
    if sealed[0] != VERSION {
        return Err(CryptoError::Version);
    }
    let enc = EncappedKey::from_bytes(&sealed[1..1 + ENC_LEN]).map_err(|_| CryptoError::Malformed)?;
    hpke::single_shot_open::<ChaCha20Poly1305, HkdfSha256, X25519HkdfSha256>(
        &OpModeR::Base,
        sk,
        &enc,
        &info(purpose),
        &sealed[1 + ENC_LEN..],
        b"",
    )
    .map_err(|_| CryptoError::Decrypt)
}

/// Opens a box sealed to this identity.
pub fn open(me: &Identity, purpose: &str, sealed: &[u8]) -> Result<Vec<u8>> {
    open_with(me.hpke_private(), purpose, sealed)
}

/// A standalone keypair, used for the moderation key (its private half is
/// kept by admins, never by the server).
pub struct BoxKeypair {
    sk: HpkePrivateKey,
    pk: HpkePublicKey,
}

impl BoxKeypair {
    pub fn from_seed(seed: &Secret32) -> Self {
        use hpke::Kem;
        let ikm = crate::derive(seed.as_bytes(), "box-keypair");
        let (sk, pk) = X25519HkdfSha256::derive_keypair(ikm.as_bytes());
        BoxKeypair { sk, pk }
    }

    pub fn public_b64(&self) -> String {
        b64::encode(self.pk.to_bytes())
    }

    pub fn open(&self, purpose: &str, sealed: &[u8]) -> Result<Vec<u8>> {
        open_with(&self.sk, purpose, sealed)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn round_trip_to_identity() {
        let me = Identity::generate();
        let sealed = seal(&me.public().enc, "request", b"wanna be my pup?").unwrap();
        assert_eq!(open(&me, "request", &sealed).unwrap(), b"wanna be my pup?");
        assert!(open(&me, "report", &sealed).is_err(), "purpose is bound");
        assert!(open(&Identity::generate(), "request", &sealed).is_err());
    }

    #[test]
    fn moderation_keypair() {
        let kp = BoxKeypair::from_seed(&Secret32([9; 32]));
        let sealed = seal(&kp.public_b64(), "report", b"evidence").unwrap();
        assert_eq!(kp.open("report", &sealed).unwrap(), b"evidence");
    }
}
