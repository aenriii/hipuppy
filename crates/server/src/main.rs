//! hi puppy! server.
//!
//! ```text
//! hipuppy-server               run the API (default)
//! hipuppy-server gen-secrets   print fresh master + OPAQUE secrets
//! hipuppy-server migrate       apply database migrations and exit
//! ```
//!
//! Configuration is documented in docs/deploy.md.

use std::net::SocketAddr;

use anyhow::{Context, Result};
use hipuppy_api::config::{Config, secret_file};
use hipuppy_crypto::Secret32;

fn database_url() -> Result<String> {
    secret_file("database_url")
        .or_else(|| std::env::var("DATABASE_URL").ok())
        .context("set DATABASE_URL (or a database_url credential)")
}

fn load_secrets() -> Result<(Secret32, Vec<u8>)> {
    let master = secret_file("master_key").context("missing master_key secret (run `hipuppy-server gen-secrets`)")?;
    let setup = secret_file("opaque_setup").context("missing opaque_setup secret (run `hipuppy-server gen-secrets`)")?;
    let master = Secret32::from_slice(&hipuppy_crypto::b64::decode(&master)?).context("master_key must be 32 bytes")?;
    Ok((master, hipuppy_crypto::b64::decode(&setup)?))
}

#[tokio::main(flavor = "multi_thread")]
async fn main() -> Result<()> {
    tracing_subscriber::fmt()
        .with_env_filter(
            tracing_subscriber::EnvFilter::try_from_default_env().unwrap_or_else(|_| "info,sqlx=warn,tower_http=info".into()),
        )
        .with_target(false)
        .init();

    match std::env::args().nth(1).as_deref() {
        Some("gen-secrets") => {
            let (master, setup) = hipuppy_api::state::generate_secrets();
            println!("master_key={master}");
            println!("opaque_setup={setup}");
            eprintln!("Store each value in its own file (master_key, opaque_setup) in $HIPUPPY_SECRETS_DIR or as systemd credentials.");
            eprintln!("Losing opaque_setup logs out every password user for good. Back it up somewhere safe.");
            return Ok(());
        }
        Some("migrate") => {
            let pool = hipuppy_db::connect(&database_url()?, 2).await?;
            hipuppy_db::migrate(&pool).await?;
            tracing::info!("migrations applied");
            return Ok(());
        }
        Some("serve") | None => {}
        Some(other) => anyhow::bail!("unknown command {other}"),
    }

    let config = Config::from_env()?;
    let (master, setup) = load_secrets()?;
    let max_conns = std::env::var("HIPUPPY_DB_CONNECTIONS").ok().and_then(|v| v.parse().ok()).unwrap_or(16);
    let pool = hipuppy_db::connect(&database_url()?, max_conns).await?;
    hipuppy_db::migrate(&pool).await?;
    let state = hipuppy_api::AppState::new(pool, config, &master, &setup)?;

    tokio::spawn(hipuppy_api::worker::run(state.clone()));

    let addr: SocketAddr = std::env::var("HIPUPPY_LISTEN").unwrap_or_else(|_| "127.0.0.1:8080".into()).parse()?;
    let listener = tokio::net::TcpListener::bind(addr).await?;
    tracing::info!(%addr, "hi puppy! is listening");
    axum::serve(listener, hipuppy_api::router(state).into_make_service_with_connect_info::<SocketAddr>())
        .with_graceful_shutdown(async {
            let _ = tokio::signal::ctrl_c().await;
        })
        .await?;
    Ok(())
}
