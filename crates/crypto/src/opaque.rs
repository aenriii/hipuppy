//! OPAQUE (RFC 9807) for email + password. The server stores a registration
//! record it can't brute-force offline without also stealing its OPRF seed,
//! and it never sees the password at all. Password stretching (Argon2id) runs
//! on the client.
//!
//! This module only pins the cipher suite and KSF parameters; callers use
//! `opaque_ke` directly with [`Suite`].

use argon2::{Algorithm, Argon2, Params, Version};
use generic_array::{ArrayLength, GenericArray};
use opaque_ke::CipherSuite;
use opaque_ke::errors::InternalError;
use opaque_ke::ksf::Ksf;

/// Argon2id with m = 64 MiB, t = 3, p = 1. Roughly 0.3–0.8 s on a phone.
pub const KSF_M_KIB: u32 = 64 * 1024;
pub const KSF_T: u32 = 3;
pub const KSF_P: u32 = 1;

/// The KSF wrapper that pins our Argon2id parameters.
#[derive(Clone)]
pub struct HardArgon2(Argon2<'static>);

impl Default for HardArgon2 {
    fn default() -> Self {
        let params = Params::new(KSF_M_KIB, KSF_T, KSF_P, None).expect("constant params are valid");
        HardArgon2(Argon2::new(Algorithm::Argon2id, Version::V0x13, params))
    }
}

impl Ksf for HardArgon2 {
    fn hash<L: ArrayLength<u8>>(&self, input: GenericArray<u8, L>) -> Result<GenericArray<u8, L>, InternalError> {
        self.0.hash(input)
    }
}

pub struct Suite;

impl CipherSuite for Suite {
    type OprfCs = opaque_ke::Ristretto255;
    type KeGroup = opaque_ke::Ristretto255;
    type KeyExchange = opaque_ke::key_exchange::tripledh::TripleDh;
    type Ksf = HardArgon2;
}

pub use opaque_ke::{
    ClientLogin, ClientLoginFinishParameters, ClientRegistration, ClientRegistrationFinishParameters,
    CredentialFinalization, CredentialRequest, CredentialResponse, RegistrationRequest, RegistrationResponse,
    RegistrationUpload, ServerLogin, ServerLoginStartParameters, ServerRegistration, ServerSetup,
};

/// Client and server must agree on these identifiers; binding them in stops
/// a record for one server being replayed against another.
pub const SERVER_IDENTIFIER: &[u8] = b"hipuppy.app";

#[cfg(test)]
mod tests {
    use super::*;
    use opaque_ke::Identifiers;
    use rand_core::OsRng;

    fn ids<'a>(user: &'a [u8]) -> Identifiers<'a> {
        Identifiers { client: Some(user), server: Some(SERVER_IDENTIFIER) }
    }

    /// Full register + login, both sides, checking the export key is stable
    /// (it's what unwraps the account root key) and the session keys match.
    #[test]
    fn register_then_login() {
        let mut rng = OsRng;
        let setup = ServerSetup::<Suite>::new(&mut rng);
        let user = b"jane@example.com";
        let pw = b"correct horse battery staple";

        let c = ClientRegistration::<Suite>::start(&mut rng, pw).unwrap();
        let s = ServerRegistration::<Suite>::start(&setup, c.message, user).unwrap();
        let c_fin = c
            .state
            .finish(&mut rng, pw, s.message, ClientRegistrationFinishParameters::new(ids(user), None))
            .unwrap();
        let registration_export_key = c_fin.export_key;
        let record = ServerRegistration::<Suite>::finish(c_fin.message);
        let record_bytes = record.serialize();

        let record = ServerRegistration::<Suite>::deserialize(&record_bytes).unwrap();
        let c = ClientLogin::<Suite>::start(&mut rng, pw).unwrap();
        let s = ServerLogin::start(
            &mut rng,
            &setup,
            Some(record),
            c.message,
            user,
            ServerLoginStartParameters { context: None, identifiers: ids(user) },
        )
        .unwrap();
        let c_fin = c
            .state
            .finish(pw, s.message, ClientLoginFinishParameters::new(None, ids(user), None))
            .unwrap();
        let s_fin = s.state.finish(c_fin.message).unwrap();
        assert_eq!(c_fin.session_key, s_fin.session_key);
        // The export key unwraps the account root key, so it must be stable.
        assert_eq!(c_fin.export_key, registration_export_key);
    }

    #[test]
    fn wrong_password_fails_on_the_client() {
        let mut rng = OsRng;
        let setup = ServerSetup::<Suite>::new(&mut rng);
        let user = b"john@example.com";
        let c = ClientRegistration::<Suite>::start(&mut rng, b"right").unwrap();
        let s = ServerRegistration::<Suite>::start(&setup, c.message, user).unwrap();
        let c_fin = c
            .state
            .finish(&mut rng, b"right", s.message, ClientRegistrationFinishParameters::new(ids(user), None))
            .unwrap();
        let record = ServerRegistration::<Suite>::finish(c_fin.message);

        let c = ClientLogin::<Suite>::start(&mut rng, b"wrong").unwrap();
        let s = ServerLogin::start(
            &mut rng,
            &setup,
            Some(record),
            c.message,
            user,
            ServerLoginStartParameters { context: None, identifiers: ids(user) },
        )
        .unwrap();
        assert!(c.state.finish(b"wrong", s.message, ClientLoginFinishParameters::new(None, ids(user), None)).is_err());
    }
}
