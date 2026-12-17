//! `/v1` routes.

pub mod blobs;
pub mod contexts;
pub mod items;
pub mod me;
pub mod reports;
pub mod requests;

use std::net::{IpAddr, SocketAddr};
use std::sync::Arc;

use axum::Router;
use axum::extract::ConnectInfo;
use axum::routing::{delete, get, post, put};
use tower_governor::GovernorLayer;
use tower_governor::errors::GovernorError;
use tower_governor::governor::GovernorConfigBuilder;
use tower_governor::key_extractor::KeyExtractor;

use crate::auth::{oauth, passkey, password, recovery, session};
use crate::state::AppState;

/// Rate-limit key: the peer address, or the first X-Forwarded-For hop when
/// we're configured to sit behind our own reverse proxy.
#[derive(Clone, Copy)]
pub struct ClientIp {
    trust_proxy: bool,
}

impl KeyExtractor for ClientIp {
    type Key = IpAddr;

    fn extract<T>(&self, req: &axum::http::Request<T>) -> Result<Self::Key, GovernorError> {
        if self.trust_proxy {
            if let Some(ip) = req
                .headers()
                .get("x-forwarded-for")
                .and_then(|v| v.to_str().ok())
                .and_then(|v| v.split(',').next())
                .and_then(|v| v.trim().parse().ok())
            {
                return Ok(ip);
            }
        }
        req.extensions()
            .get::<ConnectInfo<SocketAddr>>()
            .map(|c| c.0.ip())
            .ok_or(GovernorError::UnableToExtractKey)
    }
}

fn limiter(
    per_ms: u64,
    burst: u32,
    trust_proxy: bool,
    enabled: bool,
) -> tower::util::Either<GovernorLayer<ClientIp, governor::middleware::NoOpMiddleware>, tower::layer::util::Identity> {
    if !enabled {
        return tower::util::Either::Right(tower::layer::util::Identity::new());
    }
    let cfg = GovernorConfigBuilder::default()
        .per_millisecond(per_ms)
        .burst_size(burst)
        .key_extractor(ClientIp { trust_proxy })
        .finish()
        .expect("valid rate limit config");
    tower::util::Either::Left(GovernorLayer { config: Arc::new(cfg) })
}

pub fn router(state: AppState) -> Router {
    let tp = state.config.trust_proxy;
    let rl = state.config.rate_limit;

    // Sign-in endpoints: slow and steady (one every 2s, bursts of 10).
    let auth = Router::new()
        .route("/pow", post(session::pow))
        .route("/password/signup/start", post(password::signup_start))
        .route("/password/signup/finish", post(password::signup_finish))
        .route("/password/login/start", post(password::login_start))
        .route("/password/login/finish", post(password::login_finish))
        .route("/passkey/signup/start", post(passkey::signup_start))
        .route("/passkey/signup/finish", post(passkey::signup_finish))
        .route("/passkey/login/start", post(passkey::login_start))
        .route("/passkey/login/finish", post(passkey::login_finish))
        .route("/oauth", post(oauth::sign_in))
        .route("/oauth/signup", post(oauth::signup))
        .route("/recovery/start", post(recovery::start))
        .route("/recovery/finish", post(recovery::finish))
        .route("/refresh", post(session::refresh))
        .route("/logout", post(session::logout))
        .layer(limiter(2000, 10, tp, rl));

    let api = Router::new()
        // Me
        .route("/me", get(me::get_me).delete(me::delete_me))
        .route("/me/username", put(me::set_username))
        .route("/me/profile", put(me::set_profile))
        .route("/me/keys", get(me::keys))
        .route("/me/wraps", put(me::put_wrap).delete(me::delete_wrap))
        .route("/me/recovery", put(me::rotate_recovery))
        .route("/me/password/start", post(password::change_start))
        .route("/me/password/finish", post(password::change_finish))
        .route("/me/passkeys", get(passkey::list))
        .route("/me/passkeys/start", post(passkey::add_start))
        .route("/me/passkeys/finish", post(passkey::add_finish))
        .route("/me/passkeys/{id}", delete(passkey::remove))
        .route("/me/oauth", post(oauth::link))
        .route("/me/oauth/{provider}", delete(oauth::unlink))
        .route("/me/sessions", get(me::sessions))
        .route("/me/sessions/{id}", delete(me::end_session))
        .route("/me/push", put(me::set_push).delete(me::delete_push))
        .route("/me/notices", get(me::notices))
        .route("/me/notices/{id}", delete(me::dismiss_notice))
        .route("/me/blocks", get(me::blocks))
        .route("/me/blocks/{username}", put(me::block).delete(me::unblock))
        .route("/me/export", get(me::export))
        // People
        .route("/users/{username}", get(me::lookup))
        // Requests
        .route("/requests", get(requests::list).post(requests::create))
        .route("/requests/{id}/accept", post(requests::accept))
        .route("/requests/{id}/deny", post(requests::deny))
        .route("/requests/{id}/cancel", post(requests::cancel))
        // Contexts
        .route("/contexts", get(contexts::list))
        .route("/contexts/solo", post(contexts::create_solo))
        .route("/contexts/{id}", get(contexts::get_one).delete(contexts::leave))
        .route("/contexts/{id}/meta", put(contexts::set_meta))
        .route("/contexts/{id}/tz", put(contexts::set_tz))
        .route("/contexts/{id}/limits", put(contexts::set_limits))
        .route("/contexts/{id}/limits/ack", post(contexts::ack_limits))
        .route("/contexts/{id}/pause", post(contexts::pause))
        .route("/contexts/{id}/resume", post(contexts::resume))
        .route("/contexts/{id}/checkins", get(contexts::checkins).post(contexts::add_checkin))
        .route("/contexts/{id}/actions", get(items::list_actions).post(items::create_action))
        .route("/contexts/{id}/actions/{aid}", put(items::update_action).delete(items::delete_action))
        .route("/contexts/{id}/actions/{aid}/history", get(items::action_history))
        .route("/contexts/{id}/completions", get(items::list_completions).post(items::complete))
        .route("/contexts/{id}/completions/{cid}/void", post(items::void))
        .route("/contexts/{id}/rewards", get(items::list_rewards).post(items::create_reward))
        .route("/contexts/{id}/rewards/{rid}", put(items::update_reward).delete(items::delete_reward))
        .route("/contexts/{id}/redemptions", get(items::list_redemptions).post(items::redeem))
        .route("/contexts/{id}/redemptions/{rid}/fulfill", post(items::fulfill))
        .route("/contexts/{id}/redemptions/{rid}/decline", post(items::decline))
        .route("/contexts/{id}/ledger", get(items::ledger).post(items::adjust))
        // Blob tickets & safety
        .route("/blobs/tickets", post(blobs::tickets))
        .route("/reports", post(reports::create))
        .route("/moderation-key", get(reports::moderation_key))
        .layer(crate::body_limit(crate::JSON_BODY_LIMIT))
        .layer(limiter(50, 60, tp, rl));

    // The blob relay: capability-addressed, no session needed.
    let blob_relay = Router::new()
        .route("/blobs", put(blobs::upload))
        .route("/blobs/{id}", get(blobs::download).delete(blobs::remove))
        .layer(crate::body_limit(hipuppy_crypto::blob::BUCKETS[hipuppy_crypto::blob::BUCKETS.len() - 1] + 1024))
        .layer(limiter(200, 30, tp, rl));

    Router::new()
        .nest("/auth", auth.layer(crate::body_limit(crate::JSON_BODY_LIMIT)))
        .merge(api)
        .merge(blob_relay)
        .with_state(state)
}
