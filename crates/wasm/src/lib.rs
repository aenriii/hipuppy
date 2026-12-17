//! The web app's view of `hipuppy-core`. Same names as the Kotlin/Swift
//! bindings, camelCased by wasm-bindgen. Errors are thrown as JS `Error`s
//! whose message is the core error ("couldn't unlock that", …); the web app
//! maps them to `error.unlock` / `error.signature` / `error.generic`.

use std::sync::Arc;

use hipuppy_core as core;
use wasm_bindgen::prelude::*;

fn err(e: core::CoreError) -> JsError {
    let code = match &e {
        core::CoreError::Unlock => "unlock",
        core::CoreError::Signature => "signature",
        core::CoreError::Used => "used",
        core::CoreError::Malformed(_) => "malformed",
    };
    JsError::new(&format!("{code}: {e}"))
}

type R<T> = Result<T, JsError>;

#[wasm_bindgen(js_name = newId)]
pub fn new_id() -> String {
    core::new_id()
}

/// Blocks the calling thread: run it in a Web Worker.
#[wasm_bindgen(js_name = solvePow)]
pub fn solve_pow(challenge: String) -> R<f64> {
    core::solve_pow(challenge).map(|n| n as f64).map_err(err)
}

#[wasm_bindgen(js_name = prfSalt)]
pub fn prf_salt() -> Vec<u8> {
    core::prf_salt()
}

#[wasm_bindgen(js_name = verifyIdentity)]
pub fn verify_identity(identity_json: String) -> bool {
    core::verify_identity(identity_json)
}

#[wasm_bindgen(js_name = safetyNumber)]
pub fn safety_number(a: String, b: String) -> R<String> {
    core::safety_number(a, b).map_err(err)
}

#[wasm_bindgen(js_name = sealBox)]
pub fn seal_box(recipient_enc: String, purpose: String, plaintext: Vec<u8>) -> R<String> {
    core::seal_box(recipient_enc, purpose, plaintext).map_err(err)
}

#[wasm_bindgen(getter_with_clone)]
pub struct SealedBlob {
    pub key: String,
    pub sealed: Vec<u8>,
}

#[wasm_bindgen(js_name = blobSeal)]
pub fn blob_seal(data: Vec<u8>) -> R<SealedBlob> {
    core::blob_seal(data).map(|b| SealedBlob { key: b.key, sealed: b.sealed }).map_err(err)
}

#[wasm_bindgen(js_name = blobOpen)]
pub fn blob_open(key: String, sealed: Vec<u8>) -> R<Vec<u8>> {
    core::blob_open(key, sealed).map_err(err)
}

#[wasm_bindgen(js_name = blobMaxBytes)]
pub fn blob_max_bytes() -> f64 {
    core::blob_max_bytes() as f64
}

#[wasm_bindgen]
pub struct RecoveryCode(Arc<core::RecoveryCode>);

#[wasm_bindgen]
impl RecoveryCode {
    pub fn generate() -> RecoveryCode {
        RecoveryCode(core::RecoveryCode::generate())
    }
    pub fn parse(text: String) -> R<RecoveryCode> {
        core::RecoveryCode::parse(text).map(RecoveryCode).map_err(err)
    }
    pub fn display(&self) -> String {
        self.0.display()
    }
    #[wasm_bindgen(js_name = signChallenge)]
    pub fn sign_challenge(&self, challenge: String) -> R<String> {
        self.0.sign_challenge(challenge).map_err(err)
    }
    #[wasm_bindgen(js_name = authPublic)]
    pub fn auth_public(&self) -> String {
        self.0.auth_public()
    }
}

#[wasm_bindgen(getter_with_clone)]
pub struct PasswordFinish {
    pub message: String,
    #[wasm_bindgen(js_name = exportKey)]
    pub export_key: Vec<u8>,
}

#[wasm_bindgen]
pub struct PasswordRegistration(Arc<core::PasswordRegistration>);

#[wasm_bindgen]
impl PasswordRegistration {
    pub fn start(password: String) -> R<PasswordRegistration> {
        core::PasswordRegistration::start(password).map(PasswordRegistration).map_err(err)
    }
    pub fn request(&self) -> String {
        self.0.request()
    }
    /// Slow (Argon2id, 64 MiB): run in a Web Worker.
    pub fn finish(&self, response: String) -> R<PasswordFinish> {
        self.0.finish(response).map(|f| PasswordFinish { message: f.message, export_key: f.export_key }).map_err(err)
    }
}

#[wasm_bindgen]
pub struct PasswordLogin(Arc<core::PasswordLogin>);

#[wasm_bindgen]
impl PasswordLogin {
    pub fn start(password: String) -> R<PasswordLogin> {
        core::PasswordLogin::start(password).map(PasswordLogin).map_err(err)
    }
    pub fn request(&self) -> String {
        self.0.request()
    }
    pub fn finish(&self, response: String) -> R<PasswordFinish> {
        self.0.finish(response).map(|f| PasswordFinish { message: f.message, export_key: f.export_key }).map_err(err)
    }
}

/// `"password" | "passkey" | "recovery"`.
fn unlocker(s: &str) -> R<core::UnlockerKind> {
    Ok(match s {
        "password" => core::UnlockerKind::Password,
        "passkey" => core::UnlockerKind::Passkey,
        "recovery" => core::UnlockerKind::Recovery,
        _ => return Err(JsError::new("malformed: unknown unlocker")),
    })
}

#[wasm_bindgen]
pub struct Vault(Arc<core::Vault>);

#[wasm_bindgen]
impl Vault {
    pub fn create() -> Vault {
        Vault(core::Vault::create())
    }
    pub fn unlock(key_bundle_json: String, unlocker_kind: String, secret: Vec<u8>, credential: Option<String>) -> R<Vault> {
        core::Vault::unlock(key_bundle_json, unlocker(&unlocker_kind)?, secret, credential).map(Vault).map_err(err)
    }
    #[wasm_bindgen(js_name = unlockWithRecovery)]
    pub fn unlock_with_recovery(key_bundle_json: String, code: &RecoveryCode) -> R<Vault> {
        core::Vault::unlock_with_recovery(key_bundle_json, code.0.clone()).map(Vault).map_err(err)
    }
    #[wasm_bindgen(js_name = fromRootKey)]
    pub fn from_root_key(root_key: Vec<u8>, sealed_identity: String) -> R<Vault> {
        core::Vault::from_root_key(root_key, sealed_identity).map(Vault).map_err(err)
    }
    #[wasm_bindgen(js_name = rootKey)]
    pub fn root_key(&self) -> Vec<u8> {
        self.0.root_key()
    }
    #[wasm_bindgen(js_name = sealedIdentity)]
    pub fn sealed_identity(&self) -> String {
        self.0.sealed_identity()
    }
    #[wasm_bindgen(js_name = publicIdentity)]
    pub fn public_identity(&self) -> String {
        self.0.public_identity()
    }
    /// Returns the wrap as a JSON string.
    pub fn wrap(&self, unlocker_kind: String, secret: Vec<u8>, credential: Option<String>) -> R<String> {
        Ok(self.0.wrap(unlocker(&unlocker_kind)?, secret, credential).json)
    }
    /// `extra_wraps_json` is a JSON array of wraps from [`Vault::wrap`].
    #[wasm_bindgen(js_name = accountBundle)]
    pub fn account_bundle(&self, username: String, recovery: &RecoveryCode, extra_wraps_json: String, terms_version: i32) -> R<String> {
        let extra: Vec<serde_json::Value> = serde_json::from_str(&extra_wraps_json).map_err(|e| JsError::new(&format!("malformed: {e}")))?;
        let extra = extra.into_iter().map(|v| core::WrapRecord { json: v.to_string() }).collect();
        self.0.account_bundle(username, recovery.0.clone(), extra, terms_version, "web".into()).map_err(err)
    }
    #[wasm_bindgen(js_name = sealProfile)]
    pub fn seal_profile(&self, json: String) -> String {
        self.0.seal_profile(json)
    }
    #[wasm_bindgen(js_name = openProfile)]
    pub fn open_profile(&self, sealed: String) -> R<String> {
        self.0.open_profile(sealed).map_err(err)
    }
    #[wasm_bindgen(js_name = openBox)]
    pub fn open_box(&self, purpose: String, sealed: String) -> R<Vec<u8>> {
        self.0.open_box(purpose, sealed).map_err(err)
    }
    #[wasm_bindgen(js_name = newContext)]
    pub fn new_context(&self, context_id: String, partner_identity_json: Option<String>) -> R<NewContext> {
        let n = self.0.new_context(context_id, partner_identity_json).map_err(err)?;
        Ok(NewContext { key: Some(Context(n.key)), for_me: n.for_me, for_them: n.for_them })
    }
    #[wasm_bindgen(js_name = openContext)]
    pub fn open_context(&self, context_id: String, sealed_key_json: String, sealer_identity_json: String) -> R<Context> {
        self.0.open_context(context_id, sealed_key_json, sealer_identity_json).map(Context).map_err(err)
    }
}

#[wasm_bindgen]
pub struct NewContext {
    key: Option<Context>,
    for_me: String,
    for_them: Option<String>,
}

#[wasm_bindgen]
impl NewContext {
    /// Takes the context key out (call once).
    #[wasm_bindgen(js_name = takeKey)]
    pub fn take_key(&mut self) -> Option<Context> {
        self.key.take()
    }
    #[wasm_bindgen(getter, js_name = forMe)]
    pub fn for_me(&self) -> String {
        self.for_me.clone()
    }
    #[wasm_bindgen(getter, js_name = forThem)]
    pub fn for_them(&self) -> Option<String> {
        self.for_them.clone()
    }
}

#[wasm_bindgen]
pub struct Context(Arc<core::Context>);

#[wasm_bindgen]
impl Context {
    #[wasm_bindgen(js_name = fromBytes)]
    pub fn from_bytes(context_id: String, key: Vec<u8>) -> R<Context> {
        core::Context::from_bytes(context_id, key).map(Context).map_err(err)
    }
    #[wasm_bindgen(js_name = keyBytes)]
    pub fn key_bytes(&self) -> Vec<u8> {
        self.0.key_bytes()
    }
    pub fn id(&self) -> String {
        self.0.id()
    }
    pub fn seal(&self, kind: String, entity_id: String, json: String) -> String {
        self.0.seal(kind, entity_id, json)
    }
    pub fn open(&self, kind: String, entity_id: String, sealed: String) -> R<String> {
        self.0.open(kind, entity_id, sealed).map_err(err)
    }
}

/// The moderation keypair. Admins generate it in the browser and keep the
/// seed (e.g. in a password manager); the server only gets `publicKey()`
/// (`HIPUPPY_MODERATION_KEY`). Report evidence is sealed to it with
/// `sealBox(key, "report", json)` and opened here, never on the server.
#[wasm_bindgen]
pub struct ModerationKey(hipuppy_crypto::sealed_box::BoxKeypair, String);

#[wasm_bindgen]
impl ModerationKey {
    pub fn generate() -> ModerationKey {
        let seed = hipuppy_crypto::Secret32::random();
        let b = hipuppy_crypto::b64::encode(seed.as_bytes());
        ModerationKey(hipuppy_crypto::sealed_box::BoxKeypair::from_seed(&seed), b)
    }
    #[wasm_bindgen(js_name = fromSeed)]
    pub fn from_seed(seed_b64: String) -> R<ModerationKey> {
        let raw = hipuppy_crypto::b64::decode(seed_b64.trim()).map_err(|_| JsError::new("malformed: seed"))?;
        let seed = hipuppy_crypto::Secret32::from_slice(&raw).map_err(|_| JsError::new("malformed: seed"))?;
        Ok(ModerationKey(hipuppy_crypto::sealed_box::BoxKeypair::from_seed(&seed), seed_b64.trim().to_owned()))
    }
    /// The secret seed, to save somewhere safe. Show it once.
    pub fn seed(&self) -> String {
        self.1.clone()
    }
    #[wasm_bindgen(js_name = publicKey)]
    pub fn public_key(&self) -> String {
        self.0.public_b64()
    }
    /// Opens a sealed box (base64url) and returns the plaintext bytes.
    pub fn open(&self, purpose: String, sealed_b64: String) -> R<Vec<u8>> {
        let raw = hipuppy_crypto::b64::decode(&sealed_b64).map_err(|_| JsError::new("malformed: sealed"))?;
        self.0.open(&purpose, &raw).map_err(|_| JsError::new("unlock: couldn't open that"))
    }
}
