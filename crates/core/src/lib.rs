//! The client core: everything an app does that involves a secret.
//!
//! Apps do networking and UI; this crate does OPAQUE, key wrapping,
//! context sealing, record encryption, blob encryption and proof of work.
//! Bytes cross the boundary as base64url strings (matching the API) or raw
//! `Vec<u8>` for images; structured payloads cross as JSON strings in the
//! shapes documented in `hipuppy_model::payloads`.
//!
//! Generate bindings with:
//! `cargo run -p hipuppy-core --features cli --bin uniffi-bindgen -- generate --library <libhipuppy_core.so> --language kotlin --out-dir <dir>`

use std::sync::{Arc, Mutex};

use hipuppy_crypto::context::{ContextKey, SealedContextKey};
use hipuppy_crypto::keys::{AccountRootKey, Identity, PublicIdentity, Unlocker};
use hipuppy_crypto::opaque::{
    ClientLogin, ClientLoginFinishParameters, ClientRegistration, ClientRegistrationFinishParameters, CredentialResponse,
    RegistrationResponse, Suite,
};
use hipuppy_crypto::recovery::RecoveryCode as RawRecoveryCode;
use hipuppy_crypto::{b64, blob, sealed_box};
use sha2::Digest;
use zeroize::Zeroizing;

uniffi::setup_scaffolding!();

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum CoreError {
    /// Wrong password, recovery code, key or tampered data.
    #[error("couldn't unlock that")]
    Unlock,
    /// Input wasn't in the expected format.
    #[error("malformed input: {0}")]
    Malformed(String),
    /// A signature didn't verify: someone may be tampering.
    #[error("signature check failed")]
    Signature,
    /// The object was already used (OPAQUE states are single-use).
    #[error("already used")]
    Used,
}

impl From<hipuppy_crypto::CryptoError> for CoreError {
    fn from(e: hipuppy_crypto::CryptoError) -> Self {
        use hipuppy_crypto::CryptoError as E;
        match e {
            E::Decrypt => CoreError::Unlock,
            E::Signature => CoreError::Signature,
            other => CoreError::Malformed(other.to_string()),
        }
    }
}

impl From<serde_json::Error> for CoreError {
    fn from(e: serde_json::Error) -> Self {
        CoreError::Malformed(e.to_string())
    }
}

type R<T> = Result<T, CoreError>;

fn d(s: &str) -> R<Vec<u8>> {
    Ok(b64::decode(s)?)
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum UnlockerKind {
    Password,
    Passkey,
    Recovery,
}

impl From<UnlockerKind> for Unlocker {
    fn from(k: UnlockerKind) -> Unlocker {
        match k {
            UnlockerKind::Password => Unlocker::Password,
            UnlockerKind::Passkey => Unlocker::Passkey,
            UnlockerKind::Recovery => Unlocker::Recovery,
        }
    }
}

/// A wrapped account root key, as sent to `/me/wraps` and in sign-up bundles.
#[derive(Debug, Clone, uniffi::Record)]
pub struct WrapRecord {
    /// JSON object `{"unlocker":..,"credential":..,"wrapped":..}`.
    pub json: String,
}

// Small helpers --------------------------------------------------------------------

/// A fresh time-ordered id for anything the client creates.
#[uniffi::export]
pub fn new_id() -> String {
    uuid::Uuid::now_v7().to_string()
}

/// Solves a sign-up proof-of-work challenge. Run off the main thread.
#[uniffi::export]
pub fn solve_pow(challenge: String) -> R<u64> {
    Ok(hipuppy_crypto::pow::solve(&challenge)?)
}

/// The WebAuthn PRF salt every client uses ("first" input).
#[uniffi::export]
pub fn prf_salt() -> Vec<u8> {
    sha2::Sha256::digest(b"hi puppy! prf v1").to_vec()
}

/// Checks a published identity's binding signature.
#[uniffi::export]
pub fn verify_identity(identity_json: String) -> bool {
    serde_json::from_str::<PublicIdentity>(&identity_json).ok().is_some_and(|p| p.verify().is_ok())
}

/// The 60-digit safety number two people compare to rule out key swaps.
#[uniffi::export]
pub fn safety_number(identity_a_json: String, identity_b_json: String) -> R<String> {
    let a: PublicIdentity = serde_json::from_str(&identity_a_json)?;
    let b: PublicIdentity = serde_json::from_str(&identity_b_json)?;
    a.verify()?;
    b.verify()?;
    Ok(hipuppy_crypto::fingerprint::safety_number(&a, &b))
}

/// Seals bytes to an X25519 key (`purpose` = "request" or "report").
#[uniffi::export]
pub fn seal_box(recipient_enc: String, purpose: String, plaintext: Vec<u8>) -> R<String> {
    Ok(b64::encode(sealed_box::seal(&recipient_enc, &purpose, &plaintext)?))
}

#[derive(uniffi::Record)]
pub struct SealedBlob {
    /// Base64url key, to put in a `BlobRef`.
    pub key: String,
    /// Upload these bytes as-is.
    pub sealed: Vec<u8>,
}

/// Encrypts an image (strip metadata first!) for the blob relay.
#[uniffi::export]
pub fn blob_seal(data: Vec<u8>) -> R<SealedBlob> {
    let (key, sealed) = blob::seal(&data)?;
    Ok(SealedBlob { key: b64::encode(key.as_bytes()), sealed })
}

#[uniffi::export]
pub fn blob_open(key: String, sealed: Vec<u8>) -> R<Vec<u8>> {
    Ok(blob::open(&b64::decode32(&key)?, &sealed)?)
}

/// Largest image (after metadata stripping/compression) the relay accepts.
#[uniffi::export]
pub fn blob_max_bytes() -> u64 {
    blob::MAX_PLAINTEXT as u64
}

// Recovery codes ---------------------------------------------------------------------

#[derive(uniffi::Object)]
pub struct RecoveryCode(RawRecoveryCode);

#[uniffi::export]
impl RecoveryCode {
    #[uniffi::constructor]
    pub fn generate() -> Arc<Self> {
        Arc::new(RecoveryCode(RawRecoveryCode::generate()))
    }

    /// Parses what the person typed (case, spaces, dashes, O/0 and I/L mix-ups are fine).
    #[uniffi::constructor]
    pub fn parse(text: String) -> R<Arc<Self>> {
        Ok(Arc::new(RecoveryCode(RawRecoveryCode::parse(&text)?)))
    }

    /// `XXXX-XXXX-...` for showing (once!) and printing.
    pub fn display(&self) -> String {
        self.0.display()
    }

    /// Signs a `/auth/recovery/start` challenge (base64url in, base64url out).
    pub fn sign_challenge(&self, challenge: String) -> R<String> {
        Ok(b64::encode(self.0.sign_challenge(&d(&challenge)?)))
    }

    pub fn auth_public(&self) -> String {
        self.0.auth_public()
    }
}

// OPAQUE ---------------------------------------------------------------------------------

#[derive(uniffi::Record)]
pub struct PasswordFinish {
    /// Send to the server (`registration_upload` or `credential_finalization`).
    pub message: String,
    /// The password unlocker secret: wrap or unwrap the account root key with it.
    pub export_key: Vec<u8>,
}

/// Client side of OPAQUE registration (sign-up or password change).
#[derive(uniffi::Object)]
pub struct PasswordRegistration {
    password: Zeroizing<Vec<u8>>,
    state: Mutex<Option<ClientRegistration<Suite>>>,
    request: String,
}

#[uniffi::export]
impl PasswordRegistration {
    #[uniffi::constructor]
    pub fn start(password: String) -> R<Arc<Self>> {
        let reg = ClientRegistration::<Suite>::start(&mut rand_core::OsRng, password.as_bytes())
            .map_err(|_| CoreError::Malformed("password".into()))?;
        Ok(Arc::new(PasswordRegistration {
            password: Zeroizing::new(password.into_bytes()),
            request: b64::encode(reg.message.serialize()),
            state: Mutex::new(Some(reg.state)),
        }))
    }

    /// `registration_request` for the server.
    pub fn request(&self) -> String {
        self.request.clone()
    }

    /// Runs Argon2id (slow on purpose: call off the main thread).
    pub fn finish(&self, registration_response: String) -> R<PasswordFinish> {
        let state = self.state.lock().expect("lock").take().ok_or(CoreError::Used)?;
        let resp = RegistrationResponse::<Suite>::deserialize(&d(&registration_response)?)
            .map_err(|_| CoreError::Malformed("registration_response".into()))?;
        let fin = state
            .finish(&mut rand_core::OsRng, &self.password, resp, ClientRegistrationFinishParameters::default())
            .map_err(|_| CoreError::Unlock)?;
        Ok(PasswordFinish { message: b64::encode(fin.message.serialize()), export_key: fin.export_key.to_vec() })
    }
}

/// Client side of OPAQUE login.
#[derive(uniffi::Object)]
pub struct PasswordLogin {
    password: Zeroizing<Vec<u8>>,
    state: Mutex<Option<ClientLogin<Suite>>>,
    request: String,
}

#[uniffi::export]
impl PasswordLogin {
    #[uniffi::constructor]
    pub fn start(password: String) -> R<Arc<Self>> {
        let login = ClientLogin::<Suite>::start(&mut rand_core::OsRng, password.as_bytes())
            .map_err(|_| CoreError::Malformed("password".into()))?;
        Ok(Arc::new(PasswordLogin {
            password: Zeroizing::new(password.into_bytes()),
            request: b64::encode(login.message.serialize()),
            state: Mutex::new(Some(login.state)),
        }))
    }

    /// `credential_request` for the server.
    pub fn request(&self) -> String {
        self.request.clone()
    }

    /// Fails with `Unlock` on a wrong password (before anything is sent).
    pub fn finish(&self, credential_response: String) -> R<PasswordFinish> {
        let state = self.state.lock().expect("lock").take().ok_or(CoreError::Used)?;
        let resp = CredentialResponse::<Suite>::deserialize(&d(&credential_response)?)
            .map_err(|_| CoreError::Malformed("credential_response".into()))?;
        let fin = state
            .finish(&self.password, resp, ClientLoginFinishParameters::default())
            .map_err(|_| CoreError::Unlock)?;
        Ok(PasswordFinish { message: b64::encode(fin.message.serialize()), export_key: fin.export_key.to_vec() })
    }
}

// The vault: an unlocked account ------------------------------------------------------------

/// An unlocked account. Hold it in memory while the app is unlocked; cache
/// [`Vault::root_key`] only inside the platform keystore.
#[derive(uniffi::Object)]
pub struct Vault {
    ark: AccountRootKey,
    identity: Identity,
}

#[derive(serde::Deserialize)]
struct BundleIn {
    sealed_identity: String,
    wraps: Vec<WrapIn>,
    public_identity: PublicIdentity,
}

#[derive(serde::Deserialize)]
struct WrapIn {
    unlocker: Unlocker,
    #[serde(default)]
    credential: Option<String>,
    wrapped: String,
}

#[uniffi::export]
impl Vault {
    /// A brand-new account's keys.
    #[uniffi::constructor]
    pub fn create() -> Arc<Self> {
        Arc::new(Vault { ark: AccountRootKey::generate(), identity: Identity::generate() })
    }

    /// Unlocks with a key bundle (from a session or `/me/keys`) and one
    /// unlocker secret. For passkeys pass the credential id (base64url).
    #[uniffi::constructor]
    pub fn unlock(key_bundle_json: String, unlocker: UnlockerKind, secret: Vec<u8>, credential: Option<String>) -> R<Arc<Self>> {
        let b: BundleIn = serde_json::from_str(&key_bundle_json)?;
        let u: Unlocker = unlocker.into();
        let wrap = b
            .wraps
            .iter()
            .find(|w| w.unlocker == u && (u != Unlocker::Passkey || w.credential == credential))
            .ok_or(CoreError::Unlock)?;
        let ark = AccountRootKey::unwrap(u, &secret, &d(&wrap.wrapped)?)?;
        let identity = ark.open_identity(&d(&b.sealed_identity)?)?;
        if identity.public() != b.public_identity {
            return Err(CoreError::Signature);
        }
        Ok(Arc::new(Vault { ark, identity }))
    }

    /// Unlocks with the recovery code (new device, lost password).
    #[uniffi::constructor]
    pub fn unlock_with_recovery(key_bundle_json: String, code: Arc<RecoveryCode>) -> R<Arc<Self>> {
        Self::unlock(key_bundle_json, UnlockerKind::Recovery, code.0.secret().to_vec(), None)
    }

    /// Restores from a root key the device kept in its keystore.
    #[uniffi::constructor]
    pub fn from_root_key(root_key: Vec<u8>, sealed_identity: String) -> R<Arc<Self>> {
        let ark = AccountRootKey::from_bytes(&root_key)?;
        let identity = ark.open_identity(&d(&sealed_identity)?)?;
        Ok(Arc::new(Vault { ark, identity }))
    }

    pub fn root_key(&self) -> Vec<u8> {
        self.ark.as_bytes().to_vec()
    }

    pub fn sealed_identity(&self) -> String {
        b64::encode(self.ark.seal_identity(&self.identity))
    }

    /// `PublicIdentity` JSON.
    pub fn public_identity(&self) -> String {
        serde_json::to_string(&self.identity.public()).expect("serializable")
    }

    /// Wraps the root key for one unlocker.
    pub fn wrap(&self, unlocker: UnlockerKind, secret: Vec<u8>, credential: Option<String>) -> WrapRecord {
        let u: Unlocker = unlocker.into();
        WrapRecord {
            json: serde_json::json!({
                "unlocker": u.as_str(),
                "credential": credential,
                "wrapped": b64::encode(self.ark.wrap(u, &secret)),
            })
            .to_string(),
        }
    }

    /// The sign-up `account` object. Always includes the recovery wrap; add
    /// the password or passkey wrap in `extra_wraps`.
    pub fn account_bundle(&self, username: String, recovery: Arc<RecoveryCode>, extra_wraps: Vec<WrapRecord>, terms_version: i32, platform: String) -> R<String> {
        let mut wraps = vec![serde_json::from_str::<serde_json::Value>(&self.wrap(UnlockerKind::Recovery, recovery.0.secret().to_vec(), None).json)?];
        for w in extra_wraps {
            wraps.push(serde_json::from_str(&w.json)?);
        }
        Ok(serde_json::json!({
            "username": username,
            "public_identity": self.identity.public(),
            "sealed_identity": self.sealed_identity(),
            "recovery_pk": recovery.0.auth_public(),
            "wraps": wraps,
            "age_confirmed": true,
            "terms_version": terms_version,
            "platform": platform,
        })
        .to_string())
    }

    /// Encrypts this account's own profile (`Profile` JSON).
    pub fn seal_profile(&self, profile_json: String) -> String {
        let k = self.ark.profile_key();
        b64::encode(hipuppy_crypto::aead::seal(k.as_bytes(), profile_json.as_bytes(), hipuppy_crypto::aead::Aad::new("profile").bytes()))
    }

    pub fn open_profile(&self, sealed: String) -> R<String> {
        let k = self.ark.profile_key();
        let pt = hipuppy_crypto::aead::open(k.as_bytes(), &d(&sealed)?, hipuppy_crypto::aead::Aad::new("profile").bytes())?;
        String::from_utf8(pt).map_err(|_| CoreError::Malformed("utf-8".into()))
    }

    /// Opens a sealed box addressed to this account (request messages).
    pub fn open_box(&self, purpose: String, sealed: String) -> R<Vec<u8>> {
        Ok(sealed_box::open(&self.identity, &purpose, &d(&sealed)?)?)
    }

    /// A new context key for accepting a request (partner given) or starting
    /// solo (no partner).
    pub fn new_context(&self, context_id: String, partner_identity_json: Option<String>) -> R<NewContext> {
        let key = ContextKey::generate();
        let for_me = key.seal_to(&context_id, &self.identity, &self.identity.public())?;
        let for_them = match partner_identity_json {
            Some(j) => Some(serde_json::to_string(&key.seal_to(&context_id, &self.identity, &serde_json::from_str(&j)?)?)?),
            None => None,
        };
        Ok(NewContext {
            key: Arc::new(Context { id: context_id, key }),
            for_me: serde_json::to_string(&for_me)?,
            for_them,
        })
    }

    /// Opens a context's key. `sealer_identity_json` is the public identity
    /// of the member named by `key_sealer_id` (you or your partner).
    pub fn open_context(&self, context_id: String, sealed_key_json: String, sealer_identity_json: String) -> R<Arc<Context>> {
        let sealed: SealedContextKey = serde_json::from_str(&sealed_key_json)?;
        let sealer: PublicIdentity = serde_json::from_str(&sealer_identity_json)?;
        let key = ContextKey::open(&context_id, &self.identity, &sealed, &sealer)?;
        Ok(Arc::new(Context { id: context_id, key }))
    }
}

#[derive(uniffi::Record)]
pub struct NewContext {
    pub key: Arc<Context>,
    /// `key_for_me` / `key` (solo).
    pub for_me: String,
    /// `key_for_them`.
    pub for_them: Option<String>,
}

/// An open context key.
#[derive(uniffi::Object)]
pub struct Context {
    id: String,
    key: ContextKey,
}

#[uniffi::export]
impl Context {
    /// Restores a context key the device cached (in its keystore).
    #[uniffi::constructor]
    pub fn from_bytes(context_id: String, key: Vec<u8>) -> R<Arc<Self>> {
        Ok(Arc::new(Context { id: context_id, key: ContextKey::from_bytes(&key)? }))
    }

    pub fn key_bytes(&self) -> Vec<u8> {
        self.key.as_bytes().to_vec()
    }

    pub fn id(&self) -> String {
        self.id.clone()
    }

    /// Encrypts a JSON payload for a record. `kind` is one of `meta`,
    /// `limits`, `action`, `reward`, `completion`, `redemption`, `void`,
    /// `decline`, `ledger_note`, `checkin`; `entity_id` the record's id (the
    /// context id for `meta`/`limits`).
    pub fn seal(&self, kind: String, entity_id: String, json: String) -> String {
        b64::encode(self.key.seal(&self.id, &kind, &entity_id, json.as_bytes()))
    }

    pub fn open(&self, kind: String, entity_id: String, sealed: String) -> R<String> {
        let pt = self.key.open_record(&self.id, &kind, &entity_id, &d(&sealed)?)?;
        String::from_utf8(pt).map_err(|_| CoreError::Malformed("utf-8".into()))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn signup_bundle_then_unlock_with_recovery() {
        let v = Vault::create();
        let rc = RecoveryCode::generate();
        let bundle: serde_json::Value =
            serde_json::from_str(&v.account_bundle("jane".into(), rc.clone(), vec![], 1, "android".into()).unwrap()).unwrap();
        let kb = serde_json::json!({
            "sealed_identity": bundle["sealed_identity"],
            "wraps": bundle["wraps"],
            "public_identity": bundle["public_identity"],
        });
        let typed = RecoveryCode::parse(rc.display().to_lowercase()).unwrap();
        let back = Vault::unlock(kb.to_string(), UnlockerKind::Recovery, typed.0.secret().to_vec(), None).unwrap();
        assert_eq!(back.public_identity(), v.public_identity());
        assert!(Vault::unlock(kb.to_string(), UnlockerKind::Recovery, vec![0; 20], None).is_err());
        assert!(verify_identity(v.public_identity()));
    }

    #[test]
    fn contexts_between_two_vaults() {
        let jane = Vault::create();
        let john = Vault::create();
        let id = new_id();
        let nc = john.new_context(id.clone(), Some(jane.public_identity())).unwrap();
        let jk = jane.open_context(id.clone(), nc.for_them.unwrap(), john.public_identity()).unwrap();
        let ct = nc.key.seal("action".into(), "a1".into(), r#"{"v":1,"title":"shower"}"#.into());
        assert!(jk.open("action".into(), "a1".into(), ct.clone()).unwrap().contains("shower"));
        assert!(jk.open("reward".into(), "a1".into(), ct).is_err());
        assert_eq!(safety_number(jane.public_identity(), john.public_identity()).unwrap().len(), 71);
    }

    #[test]
    fn passwords_round_trip() {
        // Registration and login against an in-process server.
        use hipuppy_crypto::opaque::*;
        let setup = ServerSetup::<Suite>::new(&mut rand_core::OsRng);
        let reg = PasswordRegistration::start("pw".into()).unwrap();
        let req = RegistrationRequest::<Suite>::deserialize(&d(&reg.request()).unwrap()).unwrap();
        let resp = ServerRegistration::<Suite>::start(&setup, req, b"id").unwrap();
        let fin = reg.finish(b64::encode(resp.message.serialize())).unwrap();
        assert!(matches!(reg.finish(b64::encode(resp.message.serialize())), Err(CoreError::Used)));
        let record = ServerRegistration::<Suite>::finish(RegistrationUpload::<Suite>::deserialize(&d(&fin.message).unwrap()).unwrap());

        let login = PasswordLogin::start("pw".into()).unwrap();
        let req = CredentialRequest::<Suite>::deserialize(&d(&login.request()).unwrap()).unwrap();
        let s = ServerLogin::start(&mut rand_core::OsRng, &setup, Some(record), req, b"id", ServerLoginStartParameters::default()).unwrap();
        let lf = login.finish(b64::encode(s.message.serialize())).unwrap();
        assert_eq!(lf.export_key, fin.export_key);
    }
}
