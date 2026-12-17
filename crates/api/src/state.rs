use std::sync::Arc;

use anyhow::{Context, Result};
use hipuppy_crypto::Secret32;
use hipuppy_crypto::opaque::{ServerSetup, Suite};
use hmac::{Hmac, Mac};
use sha2::Sha256;
use webauthn_rs::{Webauthn, WebauthnBuilder};

use crate::config::Config;

/// Keys derived from the server's master secret. A database dump alone gives
/// an attacker none of these.
pub struct ServerKeys {
    email_index: Secret32,
    oauth_index: Secret32,
    pub totp_kek: Secret32,
    pub pow: Secret32,
    pub admin_cookie: Secret32,
}

impl ServerKeys {
    pub fn derive(master: &Secret32) -> Self {
        let d = |label| hipuppy_crypto::derive(master.as_bytes(), label);
        ServerKeys {
            email_index: d("server/email-index"),
            oauth_index: d("server/oauth-index"),
            totp_kek: d("server/totp-kek"),
            pow: d("server/pow"),
            admin_cookie: d("server/admin-cookie"),
        }
    }

    fn hmac(key: &Secret32, parts: &[&[u8]]) -> Vec<u8> {
        let mut m = Hmac::<Sha256>::new_from_slice(key.as_bytes()).expect("any key length");
        for p in parts {
            m.update(&(p.len() as u32).to_be_bytes());
            m.update(p);
        }
        m.finalize().into_bytes().to_vec()
    }

    /// Blind index for an email address. Emails are normalized (trimmed,
    /// lowercased) first; we never store the address itself.
    pub fn email_index(&self, email: &str) -> Vec<u8> {
        Self::hmac(&self.email_index, &[email.trim().to_lowercase().as_bytes()])
    }

    pub fn oauth_index(&self, provider: &str, subject: &str) -> Vec<u8> {
        Self::hmac(&self.oauth_index, &[provider.as_bytes(), subject.as_bytes()])
    }
}

#[derive(Clone)]
pub struct AppState(pub Arc<Inner>);

pub struct Inner {
    pub pool: hipuppy_db::PgPool,
    pub config: Config,
    pub keys: ServerKeys,
    pub opaque: ServerSetup<Suite>,
    pub webauthn: Webauthn,
    pub http: reqwest::Client,
    pub jwks: crate::auth::oauth::JwksCache,
    pub push: crate::push::Push,
}

impl std::ops::Deref for AppState {
    type Target = Inner;
    fn deref(&self) -> &Inner {
        &self.0
    }
}

impl AppState {
    pub fn new(pool: hipuppy_db::PgPool, config: Config, master: &Secret32, opaque_setup: &[u8]) -> Result<Self> {
        let opaque = ServerSetup::<Suite>::deserialize(opaque_setup).map_err(|e| anyhow::anyhow!("bad OPAQUE setup: {e:?}"))?;
        let mut wb = WebauthnBuilder::new(&config.rp_id, &config.web_origin)
            .context("webauthn config")?
            .rp_name("hi puppy!");
        for o in &config.extra_origins {
            wb = wb.append_allowed_origin(o);
        }
        if config.rp_id == "localhost" {
            wb = wb.allow_any_port(true);
        }
        let webauthn = wb.build().context("webauthn config")?;
        let http = reqwest::Client::builder()
            .timeout(std::time::Duration::from_secs(10))
            .user_agent("hipuppy-server")
            .build()?;
        std::fs::create_dir_all(&config.blob_dir).with_context(|| format!("creating {}", config.blob_dir.display()))?;
        Ok(AppState(Arc::new(Inner {
            pool,
            keys: ServerKeys::derive(master),
            config,
            opaque,
            webauthn,
            http,
            jwks: Default::default(),
            push: Default::default(),
        })))
    }

    pub async fn conn(&self) -> Result<hipuppy_db::PoolConn, crate::error::ApiError> {
        Ok(self.pool.acquire().await.map_err(hipuppy_db::DbError::from)?)
    }

    pub async fn tx(&self) -> Result<hipuppy_db::Transaction<'static, hipuppy_db::Postgres>, crate::error::ApiError> {
        Ok(self.pool.begin().await.map_err(hipuppy_db::DbError::from)?)
    }
}

/// Generates the two server secrets (base64url) for first-time setup.
pub fn generate_secrets() -> (String, String) {
    let master = Secret32::random();
    let setup = ServerSetup::<Suite>::new(&mut rand_core::OsRng);
    (hipuppy_crypto::b64::encode(master.as_bytes()), hipuppy_crypto::b64::encode(setup.serialize()))
}
