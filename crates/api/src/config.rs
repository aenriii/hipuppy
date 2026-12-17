//! Runtime configuration. Non-secret settings come from environment
//! variables; secrets come from files (systemd credentials in production).

use std::path::PathBuf;

use anyhow::{Context, Result, bail};
use url::Url;

#[derive(Debug, Clone)]
pub struct Config {
    /// Public base URL of the API, e.g. `https://api.hipuppy.app`.
    pub public_url: Url,
    /// WebAuthn relying party id, e.g. `hipuppy.app`.
    pub rp_id: String,
    /// Origins allowed for WebAuthn besides `web_origin`, e.g.
    /// `android:apk-key-hash:...`.
    pub extra_origins: Vec<Url>,
    /// The web app's origin (CORS + WebAuthn).
    pub web_origin: Url,
    pub blob_dir: PathBuf,
    pub blob_ttl_days: i32,
    pub pow_difficulty: u8,
    pub google_client_ids: Vec<String>,
    pub apple_client_ids: Vec<String>,
    pub discord: Option<DiscordConfig>,
    pub admin: Option<AdminConfig>,
    /// Base64url X25519 key that report evidence is sealed to. Its private
    /// half stays with moderators.
    pub moderation_key: Option<String>,
    /// Trust X-Forwarded-For (only when behind our own reverse proxy).
    pub trust_proxy: bool,
    pub terms_version: i32,
    /// Per-IP rate limiting (always on in production; tests turn it off).
    pub rate_limit: bool,
    pub push: crate::push::PushConfig,
}

#[derive(Debug, Clone)]
pub struct DiscordConfig {
    pub client_id: String,
    pub client_secret: String,
}

#[derive(Debug, Clone)]
pub struct AdminConfig {
    pub issuer: Url,
    pub client_id: String,
    pub client_secret: String,
    /// OIDC `sub`s allowed into the admin panel.
    pub allowed_subs: Vec<String>,
}

fn var(name: &str) -> Option<String> {
    std::env::var(name).ok().filter(|v| !v.trim().is_empty())
}

fn list(name: &str) -> Vec<String> {
    var(name).map(|v| v.split(',').map(|s| s.trim().to_owned()).filter(|s| !s.is_empty()).collect()).unwrap_or_default()
}

/// Reads a secret from `$CREDENTIALS_DIRECTORY/<name>` (systemd) or
/// `$HIPUPPY_SECRETS_DIR/<name>`.
pub fn secret_file(name: &str) -> Option<String> {
    for dir in [var("CREDENTIALS_DIRECTORY"), var("HIPUPPY_SECRETS_DIR")].into_iter().flatten() {
        let p = PathBuf::from(dir).join(name);
        if let Ok(s) = std::fs::read_to_string(&p) {
            return Some(s.trim().to_owned());
        }
    }
    None
}

impl Config {
    pub fn from_env() -> Result<Self> {
        let public_url: Url = var("HIPUPPY_PUBLIC_URL").unwrap_or_else(|| "http://localhost:8080".into()).parse()?;
        let web_origin: Url = var("HIPUPPY_WEB_ORIGIN").unwrap_or_else(|| "http://localhost:5173".into()).parse()?;
        let rp_id = var("HIPUPPY_RP_ID").unwrap_or_else(|| "localhost".into());
        let extra_origins = list("HIPUPPY_EXTRA_ORIGINS")
            .into_iter()
            .map(|s| s.parse().with_context(|| format!("bad origin {s}")))
            .collect::<Result<_>>()?;
        let discord = match (var("HIPUPPY_DISCORD_CLIENT_ID"), secret_file("discord_client_secret")) {
            (Some(client_id), Some(client_secret)) => Some(DiscordConfig { client_id, client_secret }),
            _ => None,
        };
        let admin = match (var("HIPUPPY_ADMIN_ISSUER"), var("HIPUPPY_ADMIN_CLIENT_ID"), secret_file("admin_client_secret")) {
            (Some(issuer), Some(client_id), Some(client_secret)) => Some(AdminConfig {
                issuer: issuer.parse()?,
                client_id,
                client_secret,
                allowed_subs: list("HIPUPPY_ADMIN_SUBS"),
            }),
            _ => None,
        };
        if admin.as_ref().is_some_and(|a| a.allowed_subs.is_empty()) {
            bail!("HIPUPPY_ADMIN_SUBS must list at least one admin");
        }
        Ok(Config {
            public_url,
            rp_id,
            extra_origins,
            web_origin,
            blob_dir: var("HIPUPPY_BLOB_DIR").unwrap_or_else(|| "./.dev/blobs".into()).into(),
            blob_ttl_days: var("HIPUPPY_BLOB_TTL_DAYS").map(|v| v.parse()).transpose()?.unwrap_or(30),
            pow_difficulty: var("HIPUPPY_POW_DIFFICULTY").map(|v| v.parse()).transpose()?.unwrap_or(20),
            google_client_ids: list("HIPUPPY_GOOGLE_CLIENT_IDS"),
            apple_client_ids: list("HIPUPPY_APPLE_CLIENT_IDS"),
            discord,
            admin,
            moderation_key: var("HIPUPPY_MODERATION_KEY"),
            trust_proxy: var("HIPUPPY_TRUST_PROXY").is_some_and(|v| v == "1" || v == "true"),
            terms_version: var("HIPUPPY_TERMS_VERSION").map(|v| v.parse()).transpose()?.unwrap_or(1),
            rate_limit: var("HIPUPPY_RATE_LIMIT").is_none_or(|v| v != "0" && v != "false"),
            push: crate::push::config_from_env()?,
        })
    }

    /// A config for tests: localhost everything, a trivial PoW.
    pub fn for_tests(blob_dir: PathBuf) -> Self {
        Config {
            public_url: "http://localhost:8080".parse().unwrap(),
            rp_id: "localhost".into(),
            extra_origins: vec![],
            web_origin: "http://localhost:5173".parse().unwrap(),
            blob_dir,
            blob_ttl_days: 30,
            pow_difficulty: 4,
            google_client_ids: vec![],
            apple_client_ids: vec![],
            discord: None,
            admin: None,
            moderation_key: None,
            trust_proxy: false,
            terms_version: 1,
            rate_limit: false,
            push: Default::default(),
        }
    }
}
