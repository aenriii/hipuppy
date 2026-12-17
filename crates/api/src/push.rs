//! Content-free push notifications.
//!
//! A push says only "something changed, come sync". It never carries a
//! context id, a name or an event type, so the push providers (Google, Apple,
//! a UnifiedPush distributor) learn nothing beyond "this device got a ping".
//! The app fetches what's new over its normal authenticated connection and
//! shows a local notification itself.
//!
//! Pings are coalesced: at most one per account every [`COALESCE`].

use std::collections::HashMap;
use std::sync::Mutex;
use std::time::{Duration, Instant};

use anyhow::{Context, Result, bail};
use jsonwebtoken::{Algorithm, EncodingKey, Header};
use serde::Deserialize;
use uuid::Uuid;

use crate::state::AppState;

const COALESCE: Duration = Duration::from_secs(20);
const PROVIDER_TOKEN_TTL: Duration = Duration::from_secs(45 * 60);

/// FCM via a Google service account.
#[derive(Clone, Deserialize)]
pub struct FcmConfig {
    pub project_id: String,
    pub client_email: String,
    pub private_key: String,
    #[serde(default = "default_token_uri")]
    pub token_uri: String,
}

fn default_token_uri() -> String {
    "https://oauth2.googleapis.com/token".into()
}

/// APNs token-based auth.
#[derive(Clone)]
pub struct ApnsConfig {
    pub key_id: String,
    pub team_id: String,
    /// The app's bundle id.
    pub topic: String,
    /// The `.p8` key, PEM.
    pub key_pem: String,
    pub sandbox: bool,
}

#[derive(Clone, Default)]
pub struct PushConfig {
    pub fcm: Option<FcmConfig>,
    pub apns: Option<ApnsConfig>,
}

// Never print keys.
impl std::fmt::Debug for PushConfig {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("PushConfig").field("fcm", &self.fcm.is_some()).field("apns", &self.apns.is_some()).finish()
    }
}

#[derive(Default)]
pub struct Push {
    last: Mutex<HashMap<Uuid, Instant>>,
    fcm_token: tokio::sync::Mutex<Option<(String, Instant)>>,
    apns_token: Mutex<Option<(String, Instant)>>,
}

/// Checks a token a client wants to register. UnifiedPush endpoints are URLs
/// we will POST to, so they must be https and not obviously internal.
pub fn validate(provider: &str, token: &str) -> Result<(), &'static str> {
    if token.is_empty() || token.len() > 1024 {
        return Err("bad push token");
    }
    match provider {
        "fcm" => Ok(()),
        "apns" => {
            if token.len() == 64 && token.chars().all(|c| c.is_ascii_hexdigit()) { Ok(()) } else { Err("bad APNs token") }
        }
        "unifiedpush" => {
            let url: url::Url = token.parse().map_err(|_| "bad UnifiedPush endpoint")?;
            if url.scheme() != "https" || !url.username().is_empty() || url.password().is_some() || url.port().is_some_and(|p| p != 443) {
                return Err("UnifiedPush endpoints must be plain https URLs");
            }
            match url.host() {
                Some(url::Host::Domain(d)) if d.contains('.') && !d.ends_with(".local") && !d.ends_with(".internal") && d != "localhost" => Ok(()),
                _ => Err("UnifiedPush endpoints must use a public host name"),
            }
        }
        _ => Err("unknown push provider"),
    }
}

impl AppState {
    /// Pings every device of these accounts, in the background.
    pub fn poke(&self, accounts: impl IntoIterator<Item = Uuid>) {
        let now = Instant::now();
        let due: Vec<Uuid> = {
            let mut last = self.push.last.lock().unwrap();
            if last.len() > 50_000 {
                last.retain(|_, t| now.duration_since(*t) < COALESCE);
            }
            accounts
                .into_iter()
                .filter(|a| {
                    let fresh = last.get(a).is_none_or(|t| now.duration_since(*t) >= COALESCE);
                    if fresh {
                        last.insert(*a, now);
                    }
                    fresh
                })
                .collect()
        };
        if due.is_empty() {
            return;
        }
        let s = self.clone();
        tokio::spawn(async move {
            if let Err(e) = s.send_pokes(&due).await {
                tracing::warn!(error = %e, "push failed");
            }
        });
    }

    /// Pings the other member of a context (nothing for solo contexts).
    pub fn poke_partner(&self, ctx: &hipuppy_db::contexts::ContextRow, me: Uuid) {
        if !ctx.is_solo() {
            self.poke([ctx.partner_of(me)]);
        }
    }

    async fn send_pokes(&self, accounts: &[Uuid]) -> Result<()> {
        let rows: Vec<(Uuid, String, String)> = hipuppy_db::sqlx::query_as(
            "SELECT p.session_id, p.provider, p.token FROM push_tokens p JOIN sessions s ON s.id = p.session_id
             WHERE s.account_id = ANY($1) AND s.refresh_expires > now()",
        )
        .bind(accounts)
        .fetch_all(&self.pool)
        .await?;
        for (session, provider, token) in rows {
            let r = match provider.as_str() {
                "unifiedpush" => self.send_unifiedpush(&token).await,
                "fcm" => self.send_fcm(&token).await,
                "apns" => self.send_apns(&token).await,
                _ => Ok(Delivery::Sent),
            };
            match r {
                Ok(Delivery::Sent) => {}
                Ok(Delivery::Gone) => {
                    hipuppy_db::sqlx::query("DELETE FROM push_tokens WHERE session_id = $1").bind(session).execute(&self.pool).await?;
                }
                Err(e) => tracing::warn!(%provider, error = %e, "push delivery failed"),
            }
        }
        Ok(())
    }

    async fn send_unifiedpush(&self, endpoint: &str) -> Result<Delivery> {
        let r = self
            .http
            .post(endpoint)
            .header("TTL", "86400")
            .header("Urgency", "normal")
            .header("Content-Type", "application/octet-stream")
            .body("1")
            .send()
            .await?;
        status_delivery(r.status().as_u16(), &[404, 410])
    }

    async fn fcm_access_token(&self, cfg: &FcmConfig) -> Result<String> {
        let mut cached = self.push.fcm_token.lock().await;
        if let Some((t, at)) = cached.as_ref()
            && at.elapsed() < PROVIDER_TOKEN_TTL
        {
            return Ok(t.clone());
        }
        let now = jiff::Timestamp::now().as_second();
        let claims = serde_json::json!({
            "iss": cfg.client_email,
            "scope": "https://www.googleapis.com/auth/firebase.messaging",
            "aud": cfg.token_uri,
            "iat": now,
            "exp": now + 3600,
        });
        let jwt = jsonwebtoken::encode(&Header::new(Algorithm::RS256), &claims, &EncodingKey::from_rsa_pem(cfg.private_key.as_bytes())?)?;
        #[derive(Deserialize)]
        struct TokenOut {
            access_token: String,
        }
        let out: TokenOut = self
            .http
            .post(&cfg.token_uri)
            .form(&[("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer"), ("assertion", jwt.as_str())])
            .send()
            .await?
            .error_for_status()?
            .json()
            .await?;
        *cached = Some((out.access_token.clone(), Instant::now()));
        Ok(out.access_token)
    }

    async fn send_fcm(&self, token: &str) -> Result<Delivery> {
        let Some(cfg) = self.config.push.fcm.as_ref() else { return Ok(Delivery::Sent) };
        let access = self.fcm_access_token(cfg).await?;
        // Data-only and high priority: the app wakes, syncs, and decides what to show.
        let body = serde_json::json!({"message": {"token": token, "data": {"sync": "1"}, "android": {"priority": "high", "ttl": "86400s"}}});
        let r = self
            .http
            .post(format!("https://fcm.googleapis.com/v1/projects/{}/messages:send", cfg.project_id))
            .bearer_auth(access)
            .json(&body)
            .send()
            .await?;
        let status = r.status().as_u16();
        if status == 404 || (status == 400 && r.text().await.unwrap_or_default().contains("UNREGISTERED")) {
            return Ok(Delivery::Gone);
        }
        status_delivery(status, &[])
    }

    fn apns_jwt(&self, cfg: &ApnsConfig) -> Result<String> {
        let mut cached = self.push.apns_token.lock().unwrap();
        if let Some((t, at)) = cached.as_ref()
            && at.elapsed() < PROVIDER_TOKEN_TTL
        {
            return Ok(t.clone());
        }
        let mut header = Header::new(Algorithm::ES256);
        header.kid = Some(cfg.key_id.clone());
        let claims = serde_json::json!({"iss": cfg.team_id, "iat": jiff::Timestamp::now().as_second()});
        let jwt = jsonwebtoken::encode(&header, &claims, &EncodingKey::from_ec_pem(cfg.key_pem.as_bytes())?)?;
        *cached = Some((jwt.clone(), Instant::now()));
        Ok(jwt)
    }

    async fn send_apns(&self, token: &str) -> Result<Delivery> {
        let Some(cfg) = self.config.push.apns.as_ref() else { return Ok(Delivery::Sent) };
        let host = if cfg.sandbox { "api.sandbox.push.apple.com" } else { "api.push.apple.com" };
        // A generic, localized alert; the notification service extension
        // syncs and may replace it with something more specific, on-device.
        let body = serde_json::json!({"aps": {"alert": {"loc-key": "push.generic"}, "sound": "default", "mutable-content": 1}});
        let r = self
            .http
            .post(format!("https://{host}/3/device/{token}"))
            .bearer_auth(self.apns_jwt(cfg)?)
            .header("apns-topic", &cfg.topic)
            .header("apns-push-type", "alert")
            .header("apns-priority", "10")
            .header("apns-collapse-id", "sync")
            .json(&body)
            .send()
            .await?;
        status_delivery(r.status().as_u16(), &[410])
    }
}

enum Delivery {
    Sent,
    Gone,
}

fn status_delivery(status: u16, gone: &[u16]) -> Result<Delivery> {
    if gone.contains(&status) {
        Ok(Delivery::Gone)
    } else if (200..300).contains(&status) {
        Ok(Delivery::Sent)
    } else {
        bail!("provider answered {status}")
    }
}

/// Reads push settings: `fcm_service_account` credential (JSON) and
/// `HIPUPPY_APNS_KEY_ID`, `HIPUPPY_APNS_TEAM_ID`, `HIPUPPY_APNS_TOPIC`,
/// `HIPUPPY_APNS_SANDBOX` plus the `apns_key` credential.
pub fn config_from_env() -> Result<PushConfig> {
    let var = |k: &str| std::env::var(k).ok().filter(|v| !v.is_empty());
    let fcm = crate::config::secret_file("fcm_service_account")
        .map(|j| serde_json::from_str::<FcmConfig>(&j).context("fcm_service_account isn't a service account JSON"))
        .transpose()?;
    let apns = match (var("HIPUPPY_APNS_KEY_ID"), var("HIPUPPY_APNS_TEAM_ID"), var("HIPUPPY_APNS_TOPIC"), crate::config::secret_file("apns_key")) {
        (Some(key_id), Some(team_id), Some(topic), Some(key_pem)) => {
            EncodingKey::from_ec_pem(key_pem.as_bytes()).context("apns_key must be the .p8 PEM")?;
            Some(ApnsConfig { key_id, team_id, topic, key_pem, sandbox: var("HIPUPPY_APNS_SANDBOX").is_some_and(|v| v == "1" || v == "true") })
        }
        _ => None,
    };
    if let Some(f) = &fcm {
        EncodingKey::from_rsa_pem(f.private_key.as_bytes()).context("fcm_service_account private_key")?;
    }
    Ok(PushConfig { fcm, apns })
}

#[cfg(test)]
mod tests {
    use super::validate;

    #[test]
    fn unifiedpush_endpoints() {
        assert!(validate("unifiedpush", "https://ntfy.sh/upAbc123").is_ok());
        for bad in ["http://ntfy.sh/x", "https://localhost/x", "https://10.0.0.1/x", "https://[::1]/x", "https://u:p@ntfy.sh/x", "https://ntfy.sh:8443/x", "https://box.local/x", "https://intranet/x"] {
            assert!(validate("unifiedpush", bad).is_err(), "{bad}");
        }
        assert!(validate("apns", &"a".repeat(64)).is_ok());
        assert!(validate("apns", "nope").is_err());
        assert!(validate("carrier-pigeon", "x").is_err());
    }
}
