//! Safety numbers: a short code two people compare in person (or over a
//! channel they trust) to be sure the server didn't swap anyone's keys.

use sha2::{Digest, Sha512};

use crate::keys::PublicIdentity;

/// 60 digits in 12 groups of 5, identical on both sides regardless of who
/// computes it.
pub fn safety_number(a: &PublicIdentity, b: &PublicIdentity) -> String {
    let mut keys = [(&a.sign, &a.enc), (&b.sign, &b.enc)];
    keys.sort();
    let mut h = Sha512::new();
    h.update(b"hipuppy-safety-number-v1");
    for (s, e) in keys {
        h.update(s.as_bytes());
        h.update([0]);
        h.update(e.as_bytes());
        h.update([0]);
    }
    let mut digest: [u8; 64] = h.finalize().into();
    // Iterate to make grinding for a lookalike number expensive.
    for _ in 0..5200 {
        digest = Sha512::digest(digest).into();
    }
    digest
        .chunks(5)
        .take(12)
        .map(|c| {
            let n = c.iter().fold(0u64, |acc, b| (acc << 8) | u64::from(*b));
            format!("{:05}", n % 100_000)
        })
        .collect::<Vec<_>>()
        .join(" ")
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::keys::Identity;

    #[test]
    fn symmetric_and_distinct() {
        let a = Identity::generate().public();
        let b = Identity::generate().public();
        let c = Identity::generate().public();
        assert_eq!(safety_number(&a, &b), safety_number(&b, &a));
        assert_ne!(safety_number(&a, &b), safety_number(&a, &c));
        assert_eq!(safety_number(&a, &b).len(), 12 * 5 + 11);
    }
}
