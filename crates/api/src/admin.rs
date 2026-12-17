//! The admin API, behind id.loveh.art (passkey-only OIDC). Filled in with the
//! web admin panel.

use axum::Router;

use crate::state::AppState;

pub fn router(state: AppState) -> Router {
    Router::new().with_state(state)
}
