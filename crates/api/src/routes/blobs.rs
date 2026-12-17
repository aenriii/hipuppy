//! The blind blob relay.
//!
//! 1. A signed-in client asks for a few single-use upload tickets.
//! 2. It uploads ciphertext with a ticket (no session); we answer with a
//!    random 256-bit blob id and a delete token.
//! 3. The id and the decryption key travel only inside an encrypted claim.
//!    Anyone holding the id can fetch the ciphertext; nobody without the key
//!    can read it.
//!
//! At rest nothing links a blob to an account or context: tickets, ids and
//! delete tokens are stored only as SHA-256 hashes, files are named by the
//! id's hash, and the only metadata kept is a size bucket and an expiry.

use std::path::PathBuf;

use axum::Json;
use axum::body::Body;
use axum::extract::{Path, State};
use axum::http::{HeaderMap, StatusCode, header};
use axum::response::{IntoResponse, Response};
use futures_util::StreamExt;
use hipuppy_crypto::blob;
use hipuppy_db::blobs as db;
use serde::{Deserialize, Serialize};
use tokio::io::AsyncWriteExt;

use crate::auth::{Authed, random_token, token_hash};
use crate::error::{ApiError, ApiResult};
use crate::state::AppState;
use crate::wire::{OK, Ok};

pub const TICKETS_PER_DAY: i32 = 200;
pub const TICKET_TTL_SECS: i64 = 60 * 60;

fn path_for(s: &AppState, id_hash: &[u8]) -> PathBuf {
    let hex: String = id_hash.iter().map(|b| format!("{b:02x}")).collect();
    s.config.blob_dir.join(&hex[..2]).join(hex)
}

#[derive(Deserialize)]
pub struct TicketsIn {
    count: u8,
}

#[derive(Serialize)]
pub struct TicketsOut {
    tickets: Vec<String>,
}

pub async fn tickets(State(s): State<AppState>, a: Authed, Json(r): Json<TicketsIn>) -> ApiResult<Json<TicketsOut>> {
    let n = i32::from(r.count.clamp(1, 10));
    let mut tx = s.tx().await?;
    if !db::take_quota(&mut tx, a.account, n, TICKETS_PER_DAY).await? {
        return Err(ApiError::TooMany);
    }
    let mut out = Vec::with_capacity(n as usize);
    for _ in 0..n {
        let t = random_token();
        db::add_ticket(&mut tx, &token_hash(&t), TICKET_TTL_SECS).await?;
        out.push(t);
    }
    tx.commit().await.map_err(hipuppy_db::DbError::from)?;
    Ok(Json(TicketsOut { tickets: out }))
}

#[derive(Serialize)]
pub struct UploadOut {
    id: String,
    delete_token: String,
    expires_in_days: i32,
}

/// `PUT /v1/blobs` with `x-blob-ticket` and the raw sealed blob as body.
pub async fn upload(State(s): State<AppState>, headers: HeaderMap, body: Body) -> ApiResult<Json<UploadOut>> {
    let ticket = headers.get("x-blob-ticket").and_then(|v| v.to_str().ok()).ok_or(ApiError::Unauthorized)?;
    let max = blob::BUCKETS[blob::BUCKETS.len() - 1];
    if let Some(len) = headers.get(header::CONTENT_LENGTH).and_then(|v| v.to_str().ok()).and_then(|v| v.parse::<usize>().ok()) {
        if !blob::is_bucket_size(len) {
            return Err(ApiError::bad("bad_size", "blobs must be padded to a bucket size"));
        }
    }
    {
        let mut c = s.conn().await?;
        if !db::redeem_ticket(&mut c, &token_hash(ticket)).await? {
            return Err(ApiError::Unauthorized);
        }
    }

    let id = random_token();
    let delete_token = random_token();
    let id_hash = token_hash(&id);
    let final_path = path_for(&s, &id_hash);
    let dir = final_path.parent().expect("has parent").to_owned();
    tokio::fs::create_dir_all(&dir).await.map_err(anyhow::Error::from)?;
    let tmp = dir.join(format!(".{}.part", random_token()));

    // Stream to disk; never hold a whole blob in memory.
    let mut f = tokio::fs::File::create(&tmp).await.map_err(anyhow::Error::from)?;
    let mut size = 0usize;
    let mut stream = body.into_data_stream();
    let result: ApiResult<()> = async {
        while let Some(chunk) = stream.next().await {
            let chunk = chunk.map_err(|_| ApiError::bad("bad_upload", "upload was interrupted"))?;
            size += chunk.len();
            if size > max {
                return Err(ApiError::TooLarge);
            }
            f.write_all(&chunk).await.map_err(anyhow::Error::from)?;
        }
        f.flush().await.map_err(anyhow::Error::from)?;
        if !blob::is_bucket_size(size) {
            return Err(ApiError::bad("bad_size", "blobs must be padded to a bucket size"));
        }
        Ok(())
    }
    .await;
    drop(f);
    if let Err(e) = result {
        let _ = tokio::fs::remove_file(&tmp).await;
        return Err(e);
    }
    tokio::fs::rename(&tmp, &final_path).await.map_err(anyhow::Error::from)?;
    let mut c = s.conn().await?;
    db::add_blob(&mut c, &id_hash, &token_hash(&delete_token), size as i32, s.config.blob_ttl_days).await?;
    Ok(Json(UploadOut { id, delete_token, expires_in_days: s.config.blob_ttl_days }))
}

fn valid_id(id: &str) -> bool {
    id.len() == 43 && id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
}

pub async fn download(State(s): State<AppState>, Path(id): Path<String>) -> ApiResult<Response> {
    if !valid_id(&id) {
        return Err(ApiError::NotFound);
    }
    let id_hash = token_hash(&id);
    {
        let mut c = s.conn().await?;
        if !db::blob_exists(&mut c, &id_hash).await? {
            return Err(ApiError::NotFound);
        }
    }
    let file = tokio::fs::File::open(path_for(&s, &id_hash)).await.map_err(|_| ApiError::NotFound)?;
    let len = file.metadata().await.map_err(anyhow::Error::from)?.len();
    let stream = tokio_util::io::ReaderStream::new(file);
    Ok((
        StatusCode::OK,
        [
            (header::CONTENT_TYPE, "application/octet-stream".to_owned()),
            (header::CONTENT_LENGTH, len.to_string()),
            (header::CACHE_CONTROL, "private, max-age=86400, immutable".to_owned()),
        ],
        Body::from_stream(stream),
    )
        .into_response())
}

pub async fn remove(State(s): State<AppState>, Path(id): Path<String>, headers: HeaderMap) -> ApiResult<Json<Ok>> {
    if !valid_id(&id) {
        return Err(ApiError::NotFound);
    }
    let token = headers.get("x-delete-token").and_then(|v| v.to_str().ok()).ok_or(ApiError::Unauthorized)?;
    let id_hash = token_hash(&id);
    let mut c = s.conn().await?;
    if !db::delete_blob(&mut c, &id_hash, &token_hash(token)).await? {
        return Err(ApiError::NotFound);
    }
    let _ = tokio::fs::remove_file(path_for(&s, &id_hash)).await;
    Ok(Json(OK))
}

/// Deletes expired blobs from the database and disk.
pub async fn gc(s: &AppState) -> anyhow::Result<usize> {
    let mut n = 0;
    loop {
        let mut c = s.pool.acquire().await?;
        let expired = db::expire_blobs(&mut c, 500).await?;
        drop(c);
        if expired.is_empty() {
            break;
        }
        for h in &expired {
            let _ = tokio::fs::remove_file(path_for(s, h)).await;
        }
        n += expired.len();
    }
    Ok(n)
}
