//! Postgres access for hi puppy!. Plain SQL, grouped by area. Every function
//! takes a `&mut PgConnection` so callers decide what runs inside a
//! transaction.

pub mod accounts;
pub mod auth;
pub mod blobs;
pub mod contexts;
pub mod items;
pub mod ledger;
pub mod safety;

pub use sqlx;
pub use sqlx::{PgConnection, PgPool, Postgres, Transaction};
pub type PoolConn = sqlx::pool::PoolConnection<Postgres>;

pub type Ts = jiff_sqlx::Timestamp;

#[derive(Debug, thiserror::Error)]
pub enum DbError {
    #[error(transparent)]
    Sqlx(#[from] sqlx::Error),
    #[error(transparent)]
    Migrate(#[from] sqlx::migrate::MigrateError),
    #[error("stored data is corrupt: {0}")]
    Corrupt(String),
}

impl DbError {
    /// True when the error is a unique-constraint violation.
    pub fn is_unique_violation(&self) -> bool {
        matches!(self, DbError::Sqlx(sqlx::Error::Database(e)) if e.is_unique_violation())
    }
}

pub type Result<T> = std::result::Result<T, DbError>;

pub async fn connect(url: &str, max_connections: u32) -> Result<PgPool> {
    let pool = sqlx::postgres::PgPoolOptions::new()
        .max_connections(max_connections)
        .acquire_timeout(std::time::Duration::from_secs(5))
        .connect(url)
        .await?;
    Ok(pool)
}

pub async fn migrate(pool: &PgPool) -> Result<()> {
    sqlx::migrate!("./migrations").run(pool).await?;
    Ok(())
}

pub fn now() -> Ts {
    Ts::from(jiff::Timestamp::now())
}

pub fn ts(t: jiff::Timestamp) -> Ts {
    Ts::from(t)
}
