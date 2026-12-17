//! Unpadded base64url, the one encoding used on the wire.

use base64::Engine;
use base64::engine::general_purpose::URL_SAFE_NO_PAD;

pub fn encode(b: impl AsRef<[u8]>) -> String {
    URL_SAFE_NO_PAD.encode(b)
}

pub fn decode(s: &str) -> crate::Result<Vec<u8>> {
    URL_SAFE_NO_PAD.decode(s).map_err(|_| crate::CryptoError::Malformed)
}

pub fn decode32(s: &str) -> crate::Result<[u8; 32]> {
    decode(s)?.try_into().map_err(|_| crate::CryptoError::Malformed)
}
