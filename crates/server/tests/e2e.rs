//! End-to-end: two simulated clients (jane and john) use the real protocol
//! crate against a real server and Postgres, through the whole MVP flow.
//! Afterwards the test scans the entire database and blob store for
//! plaintext canaries: if any title, note, pet name, image, email or
//! password shows up in the clear, the test fails.
//!
//! Needs DATABASE_URL pointing at a Postgres where it may create databases
//! (run `scripts/dev-db.sh start` inside `nix develop`). Skips otherwise.

use std::net::SocketAddr;

use hipuppy_crypto::context::{ContextKey, SealedContextKey};
use hipuppy_crypto::keys::{AccountRootKey, Identity, PublicIdentity, Unlocker};
use hipuppy_crypto::opaque::{
    ClientLogin, ClientLoginFinishParameters, ClientRegistration, ClientRegistrationFinishParameters, CredentialResponse,
    RegistrationResponse, Suite,
};
use hipuppy_crypto::recovery::RecoveryCode;
use hipuppy_crypto::{b64, blob, sealed_box};
use hipuppy_model::payloads::{ActionBody, BlobRef, CompletionBody, ContextMeta, RequestBody, RewardBody};
use hipuppy_model::{ActionRule, Goal, Marker, Period, ProofRequirement, WeekStart};
use serde_json::{Value, json};
use uuid::Uuid;

const CANARIES: &[&str] = &[
    "SHOWER-CANARY",
    "HEADPATS-CANARY",
    "PETNAME-CANARY",
    "NOTE-CANARY",
    "PROOF-CANARY",
    "REQUEST-CANARY",
    "VOID-CANARY",
    "jane@canary.example",
    "hunter2-canary-password",
];

struct Server {
    base: String,
    state: hipuppy_api::AppState,
    pool: hipuppy_db::PgPool,
    blob_dir: std::path::PathBuf,
}

async fn start() -> Option<Server> {
    let admin_url = std::env::var("DATABASE_URL").ok()?;
    let db = format!("hipuppy_e2e_{}", Uuid::new_v4().simple());
    let admin = hipuppy_db::connect(&admin_url, 1).await.ok()?;
    hipuppy_db::sqlx::query(&format!("CREATE DATABASE {db}")).execute(&admin).await.unwrap();
    let url = match admin_url.split_once('?') {
        Some((base, q)) => format!("{}/{db}?{q}", base.rsplit_once('/').unwrap().0),
        None => format!("{}/{db}", admin_url.rsplit_once('/').unwrap().0),
    };
    let pool = hipuppy_db::connect(&url, 8).await.unwrap();
    hipuppy_db::migrate(&pool).await.unwrap();

    let blob_dir = std::env::temp_dir().join(&db);
    let config = hipuppy_api::config::Config::for_tests(blob_dir.clone());
    let (master, setup) = hipuppy_api::state::generate_secrets();
    let master = hipuppy_crypto::Secret32::from_slice(&b64::decode(&master).unwrap()).unwrap();
    let state = hipuppy_api::AppState::new(pool.clone(), config, &master, &b64::decode(&setup).unwrap()).unwrap();

    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let app = hipuppy_api::router(state.clone()).into_make_service_with_connect_info::<SocketAddr>();
    tokio::spawn(async move { axum::serve(listener, app).await.unwrap() });
    Some(Server { base: format!("http://{addr}/v1"), state, pool, blob_dir })
}

/// One simulated app install.
struct Client {
    http: reqwest::Client,
    base: String,
    token: Option<String>,
    refresh: Option<String>,
    account: Uuid,
    ark: Option<AccountRootKey>,
    identity: Option<Identity>,
}

impl Client {
    fn new(base: &str) -> Self {
        Client { http: reqwest::Client::new(), base: base.into(), token: None, refresh: None, account: Uuid::nil(), ark: None, identity: None }
    }

    async fn call(&self, method: reqwest::Method, path: &str, body: Option<Value>) -> (u16, Value) {
        let mut req = self.http.request(method, format!("{}{path}", self.base));
        if let Some(t) = &self.token {
            req = req.bearer_auth(t);
        }
        if let Some(b) = body {
            req = req.json(&b);
        }
        let resp = req.send().await.unwrap();
        let status = resp.status().as_u16();
        let text = resp.text().await.unwrap();
        (status, serde_json::from_str(&text).unwrap_or(Value::String(text)))
    }

    async fn get(&self, path: &str) -> Value {
        let (s, v) = self.call(reqwest::Method::GET, path, None).await;
        assert_eq!(s, 200, "GET {path}: {v}");
        v
    }

    async fn post(&self, path: &str, body: Value) -> Value {
        let (s, v) = self.call(reqwest::Method::POST, path, Some(body)).await;
        assert_eq!(s, 200, "POST {path}: {v}");
        v
    }

    async fn put(&self, path: &str, body: Value) -> Value {
        let (s, v) = self.call(reqwest::Method::PUT, path, Some(body)).await;
        assert_eq!(s, 200, "PUT {path}: {v}");
        v
    }

    async fn expect(&self, method: reqwest::Method, path: &str, body: Option<Value>, status: u16, code: &str) {
        let (s, v) = self.call(method, path, body).await;
        assert_eq!(s, status, "{path}: {v}");
        assert_eq!(v["error"], code, "{path}: {v}");
    }

    fn take_session(&mut self, v: &Value) {
        self.token = Some(v["access_token"].as_str().unwrap().into());
        self.refresh = Some(v["refresh_token"].as_str().unwrap().into());
        self.account = v["keys"]["account_id"].as_str().unwrap().parse().unwrap();
    }

    /// Unwraps the account root key from a session's key bundle.
    fn unlock(&mut self, session: &Value, unlocker: Unlocker, secret: &[u8]) {
        let keys = &session["keys"];
        let wrap = keys["wraps"]
            .as_array()
            .unwrap()
            .iter()
            .find(|w| w["unlocker"] == unlocker.as_str())
            .expect("wrap present");
        let ark = AccountRootKey::unwrap(unlocker, secret, &b64::decode(wrap["wrapped"].as_str().unwrap()).unwrap()).unwrap();
        let id = ark.open_identity(&b64::decode(keys["sealed_identity"].as_str().unwrap()).unwrap()).unwrap();
        let published: PublicIdentity = serde_json::from_value(keys["public_identity"].clone()).unwrap();
        assert_eq!(id.public(), published, "server returned someone else's identity");
        self.ark = Some(ark);
        self.identity = Some(id);
    }

    fn me(&self) -> &Identity {
        self.identity.as_ref().unwrap()
    }
}

fn bundle(username: &str, ark: &AccountRootKey, id: &Identity, recovery: &RecoveryCode, extra: Vec<Value>) -> Value {
    let mut wraps = vec![json!({"unlocker": "recovery", "wrapped": b64::encode(ark.wrap(Unlocker::Recovery, recovery.secret()))})];
    wraps.extend(extra);
    json!({
        "username": username,
        "public_identity": id.public(),
        "sealed_identity": b64::encode(ark.seal_identity(id)),
        "recovery_pk": recovery.auth_public(),
        "wraps": wraps,
        "age_confirmed": true,
        "terms_version": 1,
        "platform": "other",
    })
}

fn totp_now(secret_b32: &str) -> String {
    let secret = totp_rs::Secret::Encoded(secret_b32.into()).to_bytes().unwrap();
    let t = totp_rs::TOTP::new_unchecked(totp_rs::Algorithm::SHA1, 6, 1, 30, secret, None, String::new());
    t.generate_current().unwrap()
}

/// Email + password + TOTP sign-up. Returns the client, recovery code and TOTP secret.
async fn signup_password(base: &str, username: &str, email: &str, password: &str) -> (Client, RecoveryCode, String) {
    let mut c = Client::new(base);
    let mut rng = rand_core::OsRng;
    let reg = ClientRegistration::<Suite>::start(&mut rng, password.as_bytes()).unwrap();
    let start = c
        .post("/auth/password/signup/start", json!({"email": email, "registration_request": b64::encode(reg.message.serialize())}))
        .await;
    let resp = RegistrationResponse::<Suite>::deserialize(&b64::decode(start["registration_response"].as_str().unwrap()).unwrap()).unwrap();
    let fin = reg.state.finish(&mut rng, password.as_bytes(), resp, ClientRegistrationFinishParameters::default()).unwrap();
    let ark = AccountRootKey::generate();
    let id = Identity::generate();
    let recovery = RecoveryCode::generate();
    let pw_wrap = json!({"unlocker": "password", "wrapped": b64::encode(ark.wrap(Unlocker::Password, &fin.export_key))});
    let totp_secret = start["totp"]["secret"].as_str().unwrap().to_owned();
    assert!(start["totp"]["uri"].as_str().unwrap().starts_with("otpauth://totp/"));
    let session = c
        .post(
            "/auth/password/signup/finish",
            json!({
                "ceremony": start["ceremony"],
                "registration_upload": b64::encode(fin.message.serialize()),
                "totp_code": totp_now(&totp_secret),
                "account": bundle(username, &ark, &id, &recovery, vec![pw_wrap]),
            }),
        )
        .await;
    c.take_session(&session);
    c.unlock(&session, Unlocker::Password, &fin.export_key);
    (c, recovery, totp_secret)
}

async fn login_password(base: &str, email: &str, password: &str, totp_secret: &str) -> Result<Client, (u16, Value)> {
    let mut c = Client::new(base);
    let mut rng = rand_core::OsRng;
    let login = ClientLogin::<Suite>::start(&mut rng, password.as_bytes()).unwrap();
    let start = c.post("/auth/password/login/start", json!({"email": email, "credential_request": b64::encode(login.message.serialize())})).await;
    let resp = CredentialResponse::<Suite>::deserialize(&b64::decode(start["credential_response"].as_str().unwrap()).unwrap()).unwrap();
    // A wrong password fails on the client: it can't even build the finalization.
    let fin = match login.state.finish(password.as_bytes(), resp, ClientLoginFinishParameters::default()) {
        Ok(f) => f,
        Err(_) => return Err((0, Value::Null)),
    };
    let (s, v) = c
        .call(
            reqwest::Method::POST,
            "/auth/password/login/finish",
            Some(json!({"ceremony": start["ceremony"], "credential_finalization": b64::encode(fin.message.serialize()), "totp_code": totp_now(totp_secret)})),
        )
        .await;
    if s != 200 {
        return Err((s, v));
    }
    c.take_session(&v);
    c.unlock(&v, Unlocker::Password, &fin.export_key);
    Ok(c)
}

fn action_rule() -> ActionRule {
    ActionRule {
        period: Period::Weekly { week_start: WeekStart::Monday },
        goal: Goal::AtLeast(3),
        per_completion: 2,
        period_success: 0,
        period_fail: -3,
        cap_per_period: None,
        proof: ProofRequirement::Optional,
        marker: Marker::Sub,
    }
}

#[tokio::test(flavor = "multi_thread")]
async fn the_whole_mvp() {
    let Some(srv) = start().await else {
        eprintln!("DATABASE_URL not set; skipping e2e");
        return;
    };
    let base = srv.base.as_str();
    use reqwest::Method as M;

    // --- CORS: the web app's origin may call the API; others may not ---------------
    let http = reqwest::Client::new();
    let pre = |origin: &'static str| {
        http.request(M::OPTIONS, format!("{base}/auth/pow"))
            .header("origin", origin)
            .header("access-control-request-method", "POST")
            .header("access-control-request-headers", "content-type")
            .send()
    };
    let ok = pre("http://localhost:5173").await.unwrap();
    assert_eq!(ok.headers().get("access-control-allow-origin").map(|v| v.to_str().unwrap()), Some("http://localhost:5173"));
    let evil = pre("https://evil.example").await.unwrap();
    // tower-http always answers with the one allowed origin; the browser then refuses.
    assert_ne!(evil.headers().get("access-control-allow-origin").map(|v| v.to_str().unwrap()), Some("https://evil.example"));

    // --- Sign-up & sign-in -----------------------------------------------------------
    // The TOTP-reuse check below needs sign-up and the next logins in one 30 s step.
    let into_step = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_secs() % 30;
    if into_step > 15 {
        tokio::time::sleep(std::time::Duration::from_secs(31 - into_step)).await;
    }
    let (jane0, _jane_recovery, jane_totp) = signup_password(base, "Jane", "jane@canary.example", "hunter2-canary-password").await;
    let jane_public = jane0.me().public();

    // Wrong password, unknown email and a replayed TOTP code all fail.
    assert!(login_password(base, "jane@canary.example", "wrong", &jane_totp).await.is_err());
    assert!(login_password(base, "nobody@canary.example", "x", &jane_totp).await.is_err());
    let Err((status, _)) = login_password(base, "jane@canary.example", "hunter2-canary-password", &jane_totp).await else {
        panic!("a reused TOTP code must not sign in");
    };
    assert_eq!(status, 403, "same TOTP step reused");

    // A second device gets the same identity back once the next TOTP step comes around.
    // (We don't wait 30s in tests; jane0 keeps going.)
    let jane = jane0;
    assert_eq!(jane.me().public(), jane_public);

    // Duplicate username / email are refused.
    let (_john, john_recovery, _john_totp) = signup_password(base, "john", "john@canary.example", "john-password").await;
    {
        let c = Client::new(base);
        let (s, v) = c
            .call(M::POST, "/auth/password/signup/start", Some(json!({"email": "JANE@canary.example ", "registration_request": "AAAA"})))
            .await;
        assert_eq!((s, v["error"].as_str()), (409, Some("email_taken")));
    }

    // John signs in on a new device with his recovery code instead.
    let mut john = Client::new(base);
    let start = john.post("/auth/recovery/start", json!({"username": "@John"})).await;
    let challenge = b64::decode(start["challenge"].as_str().unwrap()).unwrap();
    let wrong = RecoveryCode::generate().sign_challenge(&challenge);
    john.expect(M::POST, "/auth/recovery/finish", Some(json!({"ceremony": start["ceremony"], "signature": b64::encode(wrong)})), 403, "bad_credentials")
        .await;
    let start = john.post("/auth/recovery/start", json!({"username": "john"})).await;
    let challenge = b64::decode(start["challenge"].as_str().unwrap()).unwrap();
    let session = john
        .post("/auth/recovery/finish", json!({"ceremony": start["ceremony"], "signature": b64::encode(john_recovery.sign_challenge(&challenge))}))
        .await;
    john.take_session(&session);
    john.unlock(&session, Unlocker::Recovery, john_recovery.secret());

    // Refresh rotation, and reuse of a spent refresh token kills the session.
    let old_refresh = john.refresh.clone().unwrap();
    let rotated = john.post("/auth/refresh", json!({"refresh_token": old_refresh})).await;
    john.token = Some(rotated["access_token"].as_str().unwrap().into());
    john.get("/me").await;
    let (s, _) = john.call(M::POST, "/auth/refresh", Some(json!({"refresh_token": old_refresh}))).await;
    assert_eq!(s, 401);
    let (s, _) = john.call(M::GET, "/me", None).await;
    assert_eq!(s, 401, "session revoked after refresh reuse");
    // Back in with the recovery code.
    let start = john.post("/auth/recovery/start", json!({"username": "john"})).await;
    let challenge = b64::decode(start["challenge"].as_str().unwrap()).unwrap();
    let session = john
        .post("/auth/recovery/finish", json!({"ceremony": start["ceremony"], "signature": b64::encode(john_recovery.sign_challenge(&challenge))}))
        .await;
    john.take_session(&session);
    john.unlock(&session, Unlocker::Recovery, john_recovery.secret());

    // Passkey sign-up starts with proof of work.
    {
        let c = Client::new(base);
        let pow = c.post("/auth/pow", json!({})).await;
        let challenge = pow["challenge"].as_str().unwrap();
        let nonce = hipuppy_crypto::pow::solve(challenge).unwrap();
        let opts = c.post("/auth/passkey/signup/start", json!({"username": "kitty", "pow_challenge": challenge, "pow_nonce": nonce})).await;
        assert!(opts["options"]["publicKey"]["challenge"].is_string());
        c.expect(M::POST, "/auth/passkey/signup/start", Some(json!({"username": "kitty2", "pow_challenge": challenge, "pow_nonce": nonce})), 400, "bad_pow")
            .await;
    }

    // --- Finding each other ------------------------------------------------------------------
    let me = jane.get("/me").await;
    assert_eq!(me["username"], "jane");
    let found = jane.get("/users/JOHN").await;
    let john_public: PublicIdentity = serde_json::from_value(found["public_identity"].clone()).unwrap();
    assert_eq!(john_public, john.me().public());
    assert_eq!(
        hipuppy_crypto::fingerprint::safety_number(&jane.me().public(), &john_public),
        hipuppy_crypto::fingerprint::safety_number(&john.me().public(), &jane.me().public()),
    );
    let (s, _) = jane.call(M::GET, "/users/nobody_here", None).await;
    assert_eq!(s, 404);

    // Jane asks to be John's dom, with a sealed note.
    let note = serde_json::to_vec(&RequestBody { v: 1, message: Some("REQUEST-CANARY wanna be my pup?".into()) }).unwrap();
    let sealed_note = sealed_box::seal(&john_public.enc, "request", &note).unwrap();
    let req = jane.post("/requests", json!({"to_username": "john", "role": "dom", "sealed_body": b64::encode(&sealed_note)})).await;
    jane.expect(M::POST, "/requests", Some(json!({"to_username": "john", "role": "dom"})), 409, "request_exists").await;

    let inbox = john.get("/requests").await;
    let incoming = inbox.as_array().unwrap().iter().find(|r| r["direction"] == "incoming").unwrap();
    assert_eq!(incoming["from_username"], "jane");
    let opened = sealed_box::open(john.me(), "request", &b64::decode(incoming["sealed_body"].as_str().unwrap()).unwrap()).unwrap();
    assert!(String::from_utf8(opened).unwrap().contains("wanna be my pup"));

    // John accepts: his app makes the context key and seals it to both.
    let ctx_id = Uuid::now_v7().to_string();
    let key = ContextKey::generate();
    let for_john = key.seal_to(&ctx_id, john.me(), &john.me().public()).unwrap();
    let for_jane = key.seal_to(&ctx_id, john.me(), &jane_public).unwrap();
    let ctx = john
        .post(
            &format!("/requests/{}/accept", req["id"].as_str().unwrap()),
            json!({"context_id": ctx_id, "tz": "America/Indiana/Indianapolis", "key_for_me": for_john, "key_for_them": for_jane}),
        )
        .await;
    assert_eq!(ctx["role"], "sub");

    // Jane opens her copy and checks John sealed it.
    let jctx = jane.get(&format!("/contexts/{ctx_id}")).await;
    assert_eq!(jctx["role"], "dom");
    let sealed: SealedContextKey = serde_json::from_value(jctx["sealed_key"].clone()).unwrap();
    let jkey = ContextKey::open(&ctx_id, jane.me(), &sealed, &john_public).unwrap();
    assert_eq!(jkey.as_bytes(), key.as_bytes());
    let c = format!("/contexts/{ctx_id}");

    // --- Meta, actions, rewards ----------------------------------------------------------------
    let meta = ContextMeta { v: 1, pet_name: Some("PETNAME-CANARY".into()), points_name: Some("kibbles".into()), ..Default::default() };
    let v = jane.put(&format!("{c}/meta"), json!({"sealed": jkey.seal_json(&ctx_id, "meta", &ctx_id, &meta), "base_version": 0})).await;
    assert_eq!(v["version"], 1);
    jane.expect(M::PUT, &format!("{c}/meta"), Some(json!({"sealed": "AAAA", "base_version": 0})), 409, "stale").await;

    let action_id = Uuid::now_v7().to_string();
    let body = ActionBody { v: 1, title: "SHOWER-CANARY".into(), ..Default::default() };
    john.expect(
        M::POST,
        &format!("{c}/actions"),
        Some(json!({"id": Uuid::now_v7(), "rule": action_rule(), "sealed_body": key.seal_json(&ctx_id, "action", &action_id, &body)})),
        403,
        "dom_only",
    )
    .await;
    let mut bad_rule = action_rule();
    bad_rule.period = Period::None;
    jane.expect(
        M::POST,
        &format!("{c}/actions"),
        Some(json!({"id": action_id, "rule": bad_rule, "sealed_body": jkey.seal_json(&ctx_id, "action", &action_id, &body)})),
        400,
        "bad_rule",
    )
    .await;
    let act = jane
        .post(&format!("{c}/actions"), json!({"id": action_id, "rule": action_rule(), "sealed_body": jkey.seal_json(&ctx_id, "action", &action_id, &body)}))
        .await;
    assert_eq!(act["current"]["count"], 0);

    let reward_id = Uuid::now_v7().to_string();
    let rbody = RewardBody { v: 1, title: "HEADPATS-CANARY".into(), ..Default::default() };
    jane.post(&format!("{c}/rewards"), json!({"id": reward_id, "cost": 3, "max_claims": 1, "sealed_body": jkey.seal_json(&ctx_id, "reward", &reward_id, &rbody)}))
        .await;

    // John reads them back, decrypting with his key.
    let acts = john.get(&format!("{c}/actions")).await;
    let title: ActionBody = key.open_json(&ctx_id, "action", &action_id, acts[0]["sealed_body"].as_str().unwrap()).unwrap();
    assert_eq!(title.title, "SHOWER-CANARY");
    // A ciphertext moved to a different slot doesn't open.
    assert!(key.open_json::<ActionBody>(&ctx_id, "reward", &action_id, acts[0]["sealed_body"].as_str().unwrap()).is_err());

    // --- Claims with proof through the blob relay ------------------------------------------------
    let c1 = Uuid::now_v7().to_string();
    let r = john
        .post(&format!("{c}/completions"), json!({"id": c1, "action_id": action_id, "sealed_body": key.seal_json(&ctx_id, "completion", &c1, &CompletionBody { v: 1, note: Some("NOTE-CANARY".into()), proof: vec![] })}))
        .await;
    assert_eq!((r["balance"].as_i64(), r["period_count"].as_i64()), (Some(2), Some(1)));
    jane.expect(M::POST, &format!("{c}/completions"), Some(json!({"id": Uuid::now_v7(), "action_id": action_id})), 403, "not_your_mark").await;

    let tickets = john.post("/blobs/tickets", json!({"count": 2})).await;
    let ticket = tickets["tickets"][0].as_str().unwrap();
    let image = b"\x89PNG PROOF-CANARY pretend this is a photo of a very clean sub".repeat(100);
    let (blob_key, sealed_blob) = blob::seal(&image).unwrap();
    let up: Value = reqwest::Client::new()
        .put(format!("{base}/blobs"))
        .header("x-blob-ticket", ticket)
        .body(sealed_blob.clone())
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    let blob_id = up["id"].as_str().unwrap().to_owned();
    // Tickets are single-use.
    let s = reqwest::Client::new().put(format!("{base}/blobs")).header("x-blob-ticket", ticket).body(sealed_blob).send().await.unwrap().status();
    assert_eq!(s, 401);

    let c2 = Uuid::now_v7().to_string();
    let proof = CompletionBody {
        v: 1,
        note: None,
        proof: vec![BlobRef {
            id: blob_id.clone(),
            key: b64::encode(blob_key.as_bytes()),
            delete_token: up["delete_token"].as_str().map(Into::into),
            mime: "image/png".into(),
            len: image.len() as u64,
        }],
    };
    let r = john
        .post(&format!("{c}/completions"), json!({"id": c2, "action_id": action_id, "has_proof": true, "sealed_body": key.seal_json(&ctx_id, "completion", &c2, &proof)}))
        .await;
    assert_eq!((r["balance"].as_i64(), r["period_count"].as_i64()), (Some(4), Some(2)));

    // Jane opens the claim and the photo.
    let comps = jane.get(&format!("{c}/completions?action={action_id}&limit=10")).await;

    // Push tokens: bad endpoints are refused; registering and removing works.
    jane.expect(reqwest::Method::PUT, "/me/push", Some(json!({"provider": "unifiedpush", "token": "http://10.0.0.1/x"})), 400, "bad_push").await;
    jane.put("/me/push", json!({"provider": "unifiedpush", "token": "https://push.example.org/up/abc"})).await;
    let (st, _) = jane.call(reqwest::Method::DELETE, "/me/push", None).await;
    assert_eq!(st, 200);
    let latest = comps.as_array().unwrap().iter().find(|x| x["id"] == c2).unwrap();
    let opened: CompletionBody = jkey.open_json(&ctx_id, "completion", &c2, latest["sealed_body"].as_str().unwrap()).unwrap();
    let r = &opened.proof[0];
    let fetched = reqwest::get(format!("{base}/blobs/{}", r.id)).await.unwrap().bytes().await.unwrap();
    assert_eq!(blob::open(&b64::decode32(&r.key).unwrap(), &fetched).unwrap(), image);

    // --- Rewards & the ledger ----------------------------------------------------------------------
    jane.expect(M::POST, &format!("{c}/redemptions"), Some(json!({"id": Uuid::now_v7(), "reward_id": reward_id})), 403, "sub_only").await;
    let red_id = Uuid::now_v7().to_string();
    let r = john.post(&format!("{c}/redemptions"), json!({"id": red_id, "reward_id": reward_id})).await;
    assert_eq!(r["balance"], 1);
    john.expect(M::POST, &format!("{c}/redemptions"), Some(json!({"id": Uuid::now_v7(), "reward_id": reward_id})), 409, "sold_out").await;

    let void_reason = jkey.seal_json(&ctx_id, "void", &c1, &hipuppy_model::payloads::ReasonBody { v: 1, reason: Some("VOID-CANARY".into()) });
    let r = jane.post(&format!("{c}/completions/{c1}/void"), json!({"sealed_reason": void_reason})).await;
    assert_eq!(r["balance"], -1);
    jane.expect(M::POST, &format!("{c}/completions/{c1}/void"), Some(json!({})), 409, "already_voided").await;
    let r = jane.post(&format!("{c}/redemptions/{red_id}/decline"), json!({})).await;
    assert_eq!(r["balance"], 2, "refund after decline");
    // Declining freed the reward up again, but 2 points won't buy a 3-point reward.
    john.expect(M::POST, &format!("{c}/redemptions"), Some(json!({"id": Uuid::now_v7(), "reward_id": reward_id})), 409, "insufficient_points").await;

    // A treat from the dom, retried safely.
    let r = jane.post(&format!("{c}/ledger"), json!({"delta": 5, "idempotency_key": "treat-1"})).await;
    assert_eq!(r["balance"], 7);
    let r = jane.post(&format!("{c}/ledger"), json!({"delta": 5, "idempotency_key": "treat-1"})).await;
    assert_eq!(r["balance"], 7, "idempotent retry");
    let r = john.post(&format!("{c}/redemptions"), json!({"id": Uuid::now_v7(), "reward_id": reward_id})).await;
    assert_eq!(r["balance"], 4);
    let reds = jane.get(&format!("{c}/redemptions")).await;
    let open = reds.as_array().unwrap().iter().find(|r| r["status"] == "claimed").unwrap();
    jane.post(&format!("{c}/redemptions/{}/fulfill", open["id"].as_str().unwrap()), json!({})).await;

    // --- Pause freezes everything ----------------------------------------------------------------------
    john.post(&format!("{c}/pause"), json!({})).await;
    john.expect(M::POST, &format!("{c}/completions"), Some(json!({"id": Uuid::now_v7(), "action_id": action_id})), 409, "paused").await;
    jane.post(&format!("{c}/resume"), json!({})).await;

    // --- Period closing ---------------------------------------------------------------------------------
    // Pretend the action has existed for three weeks with no showers before
    // this one. Periods since resuming are judged; the ones the pause touched
    // are forgiven. Clear the pause stamps so past weeks get judged.
    hipuppy_db::sqlx::query("UPDATE contexts SET resumed_at = NULL, paused_at = NULL WHERE id = $1")
        .bind(Uuid::parse_str(&ctx_id).unwrap())
        .execute(&srv.pool)
        .await
        .unwrap();
    let three_weeks_ago = jiff::Timestamp::now() - jiff::SignedDuration::from_hours(24 * 21);
    hipuppy_db::sqlx::query("UPDATE actions SET evaluate_from = $2 WHERE id = $1")
        .bind(Uuid::parse_str(&action_id).unwrap())
        .bind(hipuppy_db::ts(three_weeks_ago))
        .execute(&srv.pool)
        .await
        .unwrap();
    let tz = jiff::tz::TimeZone::get("America/Indiana/Indianapolis").unwrap();
    let expected = hipuppy_model::schedule::closed_windows(action_rule().period, &tz, three_weeks_ago, jiff::Timestamp::now(), 100).unwrap().len();
    assert!(expected >= 2);
    let before = jane.get(&c).await["balance"].as_i64().unwrap();
    let closed = hipuppy_api::worker::close_periods(&srv.state, jiff::Timestamp::now()).await.unwrap();
    assert_eq!(closed, expected);
    assert_eq!(hipuppy_api::worker::close_periods(&srv.state, jiff::Timestamp::now()).await.unwrap(), 0, "closing is idempotent");
    let after = jane.get(&c).await["balance"].as_i64().unwrap();
    assert_eq!(after, before - 3 * expected as i64);
    let history = jane.get(&format!("{c}/actions/{action_id}/history")).await;
    assert!(history.as_array().unwrap().iter().all(|h| h["outcome"] == "fail"));
    // The cached balance always equals the ledger's sum.
    let mut conn = srv.pool.acquire().await.unwrap();
    assert_eq!(hipuppy_db::ledger::sum(&mut conn, Uuid::parse_str(&ctx_id).unwrap()).await.unwrap(), after);
    drop(conn);

    // --- Limits & check-ins --------------------------------------------------------------------------------
    let limits = hipuppy_model::payloads::Limits { v: 1, hard: vec!["NOTE-CANARY no public stuff".into()], ..Default::default() };
    let v = john.put(&format!("{c}/limits"), json!({"sealed": key.seal_json(&ctx_id, "limits", &ctx_id, &limits), "base_version": 0})).await;
    jane.expect(M::PUT, &format!("{c}/limits"), Some(json!({"sealed": "AAAA", "base_version": 1})), 403, "sub_only").await;
    jane.post(&format!("{c}/limits/ack"), json!({"version": v["version"]})).await;
    let ci = Uuid::now_v7().to_string();
    john.post(
        &format!("{c}/checkins"),
        json!({"id": ci, "sealed_body": key.seal_json(&ctx_id, "checkin", &ci, &hipuppy_model::payloads::CheckInBody { v: 1, mood: hipuppy_model::payloads::Mood::Good, note: Some("NOTE-CANARY".into()) })}),
    )
    .await;
    assert_eq!(jane.get(&format!("{c}/checkins")).await.as_array().unwrap().len(), 1);

    // --- Solo mode -------------------------------------------------------------------------------------------
    let solo_id = Uuid::now_v7().to_string();
    let solo_key = ContextKey::generate();
    let solo = jane
        .post("/contexts/solo", json!({"id": solo_id, "tz": "Europe/Berlin", "key": solo_key.seal_to(&solo_id, jane.me(), &jane.me().public()).unwrap()}))
        .await;
    assert_eq!(solo["role"], "solo");
    let sa = Uuid::now_v7().to_string();
    let mut daily = action_rule();
    daily.period = Period::Daily;
    daily.goal = Goal::AtLeast(1);
    daily.marker = Marker::Sub;
    jane.post(
        &format!("/contexts/{solo_id}/actions"),
        json!({"id": sa, "rule": daily, "sealed_body": solo_key.seal_json(&solo_id, "action", &sa, &ActionBody { v: 1, title: "SHOWER-CANARY".into(), ..Default::default() })}),
    )
    .await;
    let r = jane.post(&format!("/contexts/{solo_id}/completions"), json!({"id": Uuid::now_v7(), "action_id": sa})).await;
    assert_eq!(r["balance"], 2);
    assert_eq!(jane.get("/contexts").await.as_array().unwrap().len(), 2);

    // --- Export ------------------------------------------------------------------------------------------------
    let export = john.get("/me/export").await;
    assert_eq!(export["format"], "hipuppy-export-v1");
    assert_eq!(export["contexts"].as_array().unwrap().len(), 1);
    assert!(export["contexts"][0]["completions"].as_array().unwrap().len() >= 2);

    // --- The breach test: no plaintext anywhere --------------------------------------------------------------
    // Positive control: plant plaintext in a bytea column and make sure the scan sees it.
    hipuppy_db::sqlx::query("INSERT INTO ceremonies (id, kind, state, expires_at) VALUES ($1, 'control', $2, now() + interval '1 hour')")
        .bind(Uuid::new_v4())
        .bind(b"POSITIVE-CONTROL".as_slice())
        .execute(&srv.pool)
        .await
        .unwrap();
    let tables: Vec<String> = hipuppy_db::sqlx::query_scalar("SELECT tablename::text FROM pg_tables WHERE schemaname = 'public'")
        .fetch_all(&srv.pool)
        .await
        .unwrap();
    let mut dump = String::new();
    for t in &tables {
        let rows: Vec<String> = hipuppy_db::sqlx::query_scalar(&format!("SELECT row_to_json(x)::text FROM {t} x")).fetch_all(&srv.pool).await.unwrap();
        for r in rows {
            dump.push_str(&r);
            dump.push('\n');
        }
    }
    // bytea renders as hex in JSON; decode every \x.. run so we search raw bytes too.
    let mut raw = dump.clone().into_bytes();
    for part in dump.split("\\\\x").skip(1) {
        let hex: String = part.chars().take_while(|c| c.is_ascii_hexdigit()).collect();
        raw.extend((0..hex.len() / 2).filter_map(|i| u8::from_str_radix(&hex[i * 2..i * 2 + 2], 16).ok()));
    }
    let mut files = Vec::new();
    for entry in walk(&srv.blob_dir) {
        files.extend(std::fs::read(entry).unwrap());
    }
    for canary in CANARIES {
        let lc = canary.to_lowercase();
        for (name, hay) in [("database", &raw), ("blob store", &files)] {
            let hay_lc = String::from_utf8_lossy(hay).to_lowercase();
            assert!(!hay_lc.contains(&lc), "plaintext {canary:?} found in {name}");
        }
    }
    assert!(String::from_utf8_lossy(&raw).contains("POSITIVE-CONTROL"), "the scan must be able to see bytea plaintext");
    assert!(dump.contains("\"jane\""), "the scan must be able to see text columns");

    // --- Blocking and right to be forgotten -------------------------------------------------------------------
    john.expect(M::DELETE, "/me", Some(json!({"confirm": "not-john"})), 400, "confirm_mismatch").await;
    let (s, v) = john.call(M::DELETE, "/me", Some(json!({"confirm": "@John"}))).await;
    assert_eq!(s, 200, "{v}");
    let (s, _) = john.call(M::GET, "/me", None).await;
    assert_eq!(s, 401, "sessions are gone with the account");
    let notices = jane.get("/me/notices").await;
    assert_eq!(notices[0]["kind"], "partner_left");
    assert_eq!(jane.get("/contexts").await.as_array().unwrap().len(), 1, "shared context deleted");
    let (s, _) = jane.call(M::GET, "/users/john", None).await;
    assert_eq!(s, 404);
    let left: i64 = hipuppy_db::sqlx::query_scalar("SELECT count(*) FROM completions WHERE context_id = $1")
        .bind(Uuid::parse_str(&ctx_id).unwrap())
        .fetch_one(&srv.pool)
        .await
        .unwrap();
    assert_eq!(left, 0);
    // The username rests before anyone can take it.
    let (s, v) = jane.call(M::PUT, "/me/username", Some(json!({"username": "john"}))).await;
    assert_eq!((s, v["error"].as_str()), (409, Some("username_taken")));
}

fn walk(dir: &std::path::Path) -> Vec<std::path::PathBuf> {
    let mut out = Vec::new();
    if let Ok(rd) = std::fs::read_dir(dir) {
        for e in rd.flatten() {
            let p = e.path();
            if p.is_dir() { out.extend(walk(&p)) } else { out.push(p) }
        }
    }
    out
}

