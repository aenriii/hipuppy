//! The hi puppy! HTTP API (`/v1`) and admin API (`/admin`).

pub mod admin;
pub mod auth;
pub mod config;
pub mod error;
pub mod push;
pub mod routes;
pub mod state;
pub mod wire;
pub mod worker;

use std::time::Duration;

use axum::Router;
use axum::http::{HeaderValue, header};
use tower_http::limit::RequestBodyLimitLayer;
use tower_http::set_header::SetResponseHeaderLayer;
use tower_http::timeout::TimeoutLayer;
use tower_http::cors::CorsLayer;
use tower_http::trace::TraceLayer;
use axum::http::{HeaderName, Method};

pub use state::AppState;

/// JSON bodies are small; blobs have their own, larger limit.
pub const JSON_BODY_LIMIT: usize = 256 * 1024;

pub fn router(state: AppState) -> Router {
    // The web app is the only browser origin. The API uses bearer tokens (no
    // cookies), so it needs no credentials; the admin API uses a cookie.
    let origin = HeaderValue::from_str(&state.config.web_origin.origin().ascii_serialization()).expect("origin is a valid header");
    let api_cors = CorsLayer::new()
        .allow_origin(origin.clone())
        .allow_methods([Method::GET, Method::POST, Method::PUT, Method::DELETE])
        .allow_headers([header::AUTHORIZATION, header::CONTENT_TYPE, HeaderName::from_static("x-blob-ticket"), HeaderName::from_static("x-delete-token")])
        .max_age(Duration::from_secs(3600));
    let admin_cors = CorsLayer::new()
        .allow_origin(origin)
        .allow_methods([Method::GET, Method::POST])
        .allow_headers([header::CONTENT_TYPE, HeaderName::from_static("x-admin")])
        .allow_credentials(true)
        .max_age(Duration::from_secs(3600));
    let api = routes::router(state.clone()).layer(api_cors);
    let admin = admin::router(state.clone()).layer(admin_cors);

    Router::new()
        .nest("/v1", api)
        .nest("/admin", admin)
        .route("/healthz", axum::routing::get(|| async { "ok" }))
        .layer(TraceLayer::new_for_http().make_span_with(|req: &axum::http::Request<_>| {
            // Paths only: never query strings, headers or bodies.
            tracing::info_span!("req", method = %req.method(), path = %req.uri().path())
        }))
        .layer(TimeoutLayer::with_status_code(axum::http::StatusCode::REQUEST_TIMEOUT, Duration::from_secs(30)))
        .layer(SetResponseHeaderLayer::overriding(
            header::STRICT_TRANSPORT_SECURITY,
            HeaderValue::from_static("max-age=63072000; includeSubDomains; preload"),
        ))
        .layer(SetResponseHeaderLayer::overriding(header::X_CONTENT_TYPE_OPTIONS, HeaderValue::from_static("nosniff")))
        .layer(SetResponseHeaderLayer::overriding(header::REFERRER_POLICY, HeaderValue::from_static("no-referrer")))
        .layer(SetResponseHeaderLayer::overriding(header::X_FRAME_OPTIONS, HeaderValue::from_static("DENY")))
        .layer(SetResponseHeaderLayer::if_not_present(header::CACHE_CONTROL, HeaderValue::from_static("no-store")))
        .layer(SetResponseHeaderLayer::overriding(
            header::CONTENT_SECURITY_POLICY,
            HeaderValue::from_static("default-src 'none'; frame-ancestors 'none'"),
        ))
}

pub(crate) fn body_limit(n: usize) -> RequestBodyLimitLayer {
    RequestBodyLimitLayer::new(n)
}
