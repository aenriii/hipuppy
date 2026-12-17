//! API errors. Every error response is `{"error": "<code>", "message": "..."}`.
//! Clients key their (localized) copy off `error`; `message` is for humans
//! reading logs and is English only.

use axum::Json;
use axum::http::StatusCode;
use axum::response::{IntoResponse, Response};
use serde::Serialize;

#[derive(Debug, thiserror::Error)]
pub enum ApiError {
    #[error("{1}")]
    BadRequest(&'static str, String),
    #[error("not signed in")]
    Unauthorized,
    #[error("{1}")]
    Forbidden(&'static str, &'static str),
    #[error("not found")]
    NotFound,
    #[error("{1}")]
    Conflict(&'static str, &'static str),
    #[error("slow down a little")]
    TooMany,
    #[error("payload too large")]
    TooLarge,
    #[error("{1}")]
    Unavailable(&'static str, &'static str),
    #[error(transparent)]
    Internal(#[from] anyhow::Error),
}

impl ApiError {
    pub fn bad(code: &'static str, msg: impl Into<String>) -> Self {
        ApiError::BadRequest(code, msg.into())
    }

    fn code(&self) -> &'static str {
        match self {
            ApiError::BadRequest(c, _) | ApiError::Forbidden(c, _) | ApiError::Conflict(c, _) | ApiError::Unavailable(c, _) => c,
            ApiError::Unauthorized => "unauthorized",
            ApiError::NotFound => "not_found",
            ApiError::TooMany => "rate_limited",
            ApiError::TooLarge => "too_large",
            ApiError::Internal(_) => "internal",
        }
    }

    fn status(&self) -> StatusCode {
        match self {
            ApiError::BadRequest(..) => StatusCode::BAD_REQUEST,
            ApiError::Unauthorized => StatusCode::UNAUTHORIZED,
            ApiError::Forbidden(..) => StatusCode::FORBIDDEN,
            ApiError::NotFound => StatusCode::NOT_FOUND,
            ApiError::Conflict(..) => StatusCode::CONFLICT,
            ApiError::TooMany => StatusCode::TOO_MANY_REQUESTS,
            ApiError::TooLarge => StatusCode::PAYLOAD_TOO_LARGE,
            ApiError::Unavailable(..) => StatusCode::SERVICE_UNAVAILABLE,
            ApiError::Internal(_) => StatusCode::INTERNAL_SERVER_ERROR,
        }
    }
}

#[derive(Serialize)]
struct Body<'a> {
    error: &'a str,
    message: String,
}

impl IntoResponse for ApiError {
    fn into_response(self) -> Response {
        if let ApiError::Internal(e) = &self {
            tracing::error!(error = ?e, "internal error");
        }
        let message = match &self {
            ApiError::Internal(_) => "something went wrong on our side".to_owned(),
            other => other.to_string(),
        };
        (self.status(), Json(Body { error: self.code(), message })).into_response()
    }
}

impl From<hipuppy_db::DbError> for ApiError {
    fn from(e: hipuppy_db::DbError) -> Self {
        ApiError::Internal(e.into())
    }
}

impl From<hipuppy_crypto::CryptoError> for ApiError {
    fn from(e: hipuppy_crypto::CryptoError) -> Self {
        ApiError::bad("bad_crypto", e.to_string())
    }
}

impl From<axum::extract::rejection::JsonRejection> for ApiError {
    fn from(e: axum::extract::rejection::JsonRejection) -> Self {
        ApiError::bad("bad_json", e.body_text())
    }
}

pub type ApiResult<T> = Result<T, ApiError>;
