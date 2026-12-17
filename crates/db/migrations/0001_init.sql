-- hi puppy! initial schema.
--
-- Rule of thumb: columns named sealed_* hold client-side ciphertext the
-- server cannot read. Everything else is metadata the server needs to do its
-- job, and docs/security/threat-model.md lists all of it.

-- Accounts ------------------------------------------------------------------

CREATE TABLE accounts (
    id               uuid PRIMARY KEY,
    created_at       timestamptz NOT NULL DEFAULT now(),
    -- Public identity (base64url): Ed25519 key, X25519 key, binding signature.
    sign_pk          text NOT NULL,
    enc_pk           text NOT NULL,
    enc_binding      text NOT NULL,
    -- Identity seed sealed under the account root key.
    sealed_identity  bytea NOT NULL,
    -- Profile sealed under the account's profile key.
    sealed_profile   bytea,
    -- Ed25519 public key derived from the recovery code; proves possession of
    -- the code without the server ever seeing it.
    recovery_pk      text NOT NULL,
    age_attested_at  timestamptz NOT NULL,
    terms_version    integer NOT NULL,
    banned_at        timestamptz
);

-- The account root key, wrapped once per unlocker.
CREATE TABLE ark_wraps (
    id           uuid PRIMARY KEY,
    account_id   uuid NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    unlocker     text NOT NULL CHECK (unlocker IN ('password', 'passkey', 'recovery')),
    -- For passkey wraps: which credential (base64url credential id).
    credential   text,
    wrapped      bytea NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ark_wraps_one_per_unlocker
    ON ark_wraps (account_id, unlocker, coalesce(credential, ''));

CREATE TABLE usernames (
    username    text PRIMARY KEY,
    account_id  uuid NOT NULL UNIQUE REFERENCES accounts(id) ON DELETE CASCADE,
    created_at  timestamptz NOT NULL DEFAULT now()
);

-- Freed usernames rest for a while before anyone else can take them.
CREATE TABLE username_cooldowns (
    username  text PRIMARY KEY,
    until     timestamptz NOT NULL
);

-- Email + password (OPAQUE). We keep no email address: only a keyed hash of
-- it to find the account, and the OPAQUE record.
CREATE TABLE password_logins (
    account_id      uuid PRIMARY KEY REFERENCES accounts(id) ON DELETE CASCADE,
    email_index     bytea NOT NULL UNIQUE,
    opaque_record   bytea NOT NULL,
    -- TOTP secret encrypted with the server key (the server must verify codes).
    totp_sealed     bytea NOT NULL,
    totp_last_step  bigint NOT NULL DEFAULT 0,
    created_at      timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE passkeys (
    id             uuid PRIMARY KEY,
    account_id     uuid NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    credential_id  bytea NOT NULL UNIQUE,
    passkey        jsonb NOT NULL,
    created_at     timestamptz NOT NULL DEFAULT now(),
    last_used_at   timestamptz
);
CREATE INDEX passkeys_account ON passkeys (account_id);

-- OAuth subjects are stored as keyed hashes too.
CREATE TABLE oauth_identities (
    provider       text NOT NULL CHECK (provider IN ('google', 'apple', 'discord')),
    subject_index  bytea NOT NULL,
    account_id     uuid NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    created_at     timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (provider, subject_index)
);
CREATE INDEX oauth_account ON oauth_identities (account_id);

-- Sessions -----------------------------------------------------------------

CREATE TABLE sessions (
    id              uuid PRIMARY KEY,
    account_id      uuid NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    platform        text NOT NULL CHECK (platform IN ('android', 'ios', 'web', 'other')),
    access_hash     bytea NOT NULL UNIQUE,
    access_expires  timestamptz NOT NULL,
    refresh_hash    bytea NOT NULL UNIQUE,
    refresh_expires timestamptz NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    last_seen_at    timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX sessions_account ON sessions (account_id);

-- Refresh tokens that were already rotated away. Presenting one again means
-- it leaked, so the whole session is revoked.
CREATE TABLE spent_refresh_tokens (
    hash        bytea PRIMARY KEY,
    session_id  uuid NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,
    spent_at    timestamptz NOT NULL DEFAULT now()
);

-- Short-lived server state for multi-step logins (OPAQUE, WebAuthn, PoW).
CREATE TABLE ceremonies (
    id          uuid PRIMARY KEY,
    kind        text NOT NULL,
    state       bytea NOT NULL,
    expires_at  timestamptz NOT NULL
);
CREATE INDEX ceremonies_expiry ON ceremonies (expires_at);

CREATE TABLE pow_spent (
    challenge_hash  bytea PRIMARY KEY,
    expires_at      timestamptz NOT NULL
);

-- Relationships --------------------------------------------------------------

CREATE TABLE blocks (
    blocker_id  uuid NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    blocked_id  uuid NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    created_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (blocker_id, blocked_id)
);

CREATE TABLE context_requests (
    id            uuid PRIMARY KEY,
    from_id       uuid NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    to_id         uuid NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    -- The role the *sender* wants to take.
    from_role     text NOT NULL CHECK (from_role IN ('dom', 'sub')),
    status        text NOT NULL DEFAULT 'pending'
                  CHECK (status IN ('pending', 'accepted', 'denied', 'cancelled')),
    -- Optional message, HPKE-sealed to the recipient.
    sealed_body   bytea,
    created_at    timestamptz NOT NULL DEFAULT now(),
    responded_at  timestamptz
);
CREATE UNIQUE INDEX context_requests_one_pending
    ON context_requests (from_id, to_id, from_role) WHERE status = 'pending';
CREATE INDEX context_requests_to ON context_requests (to_id) WHERE status = 'pending';

CREATE TABLE contexts (
    id                  uuid PRIMARY KEY,
    dom_id              uuid NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    sub_id              uuid NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    -- Whoever sealed the context key (the accepter, or the owner of a solo context).
    key_sealer_id       uuid NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    status              text NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'paused', 'ended')),
    tz                  text NOT NULL,
    balance             bigint NOT NULL DEFAULT 0,
    created_at          timestamptz NOT NULL DEFAULT now(),
    paused_at           timestamptz,
    resumed_at          timestamptz,
    sealed_meta         bytea,
    meta_version        integer NOT NULL DEFAULT 0,
    sealed_limits       bytea,
    limits_version      integer NOT NULL DEFAULT 0,
    limits_ack_version  integer NOT NULL DEFAULT 0,
    UNIQUE (dom_id, sub_id)
);
CREATE INDEX contexts_sub ON contexts (sub_id);

CREATE TABLE context_keys (
    context_id  uuid NOT NULL REFERENCES contexts(id) ON DELETE CASCADE,
    account_id  uuid NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    sealed      jsonb NOT NULL,
    PRIMARY KEY (context_id, account_id)
);

-- Things to do -------------------------------------------------------------

CREATE TABLE actions (
    id               uuid PRIMARY KEY,
    context_id       uuid NOT NULL REFERENCES contexts(id) ON DELETE CASCADE,
    rule             jsonb NOT NULL,
    sealed_body      bytea NOT NULL,
    active           boolean NOT NULL DEFAULT true,
    created_at       timestamptz NOT NULL DEFAULT now(),
    updated_at       timestamptz NOT NULL DEFAULT now(),
    -- The worker only closes periods that started at or after this instant.
    evaluate_from    timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX actions_context ON actions (context_id);

CREATE TABLE completions (
    id                   uuid PRIMARY KEY,
    context_id           uuid NOT NULL REFERENCES contexts(id) ON DELETE CASCADE,
    action_id            uuid NOT NULL REFERENCES actions(id) ON DELETE CASCADE,
    period_key           text NOT NULL,
    marked_by            uuid REFERENCES accounts(id) ON DELETE SET NULL,
    points               integer NOT NULL,
    has_proof            boolean NOT NULL DEFAULT false,
    sealed_body          bytea,
    created_at           timestamptz NOT NULL DEFAULT now(),
    voided_at            timestamptz,
    sealed_void_reason   bytea
);
CREATE INDEX completions_period ON completions (action_id, period_key) WHERE voided_at IS NULL;
CREATE INDEX completions_context ON completions (context_id, created_at DESC);

CREATE TABLE period_closes (
    action_id   uuid NOT NULL REFERENCES actions(id) ON DELETE CASCADE,
    period_key  text NOT NULL,
    outcome     text NOT NULL CHECK (outcome IN ('success', 'fail', 'neutral', 'forgiven')),
    count       integer NOT NULL,
    delta       integer NOT NULL,
    closed_at   timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (action_id, period_key)
);

-- Things to earn ---------------------------------------------------------------

CREATE TABLE rewards (
    id             uuid PRIMARY KEY,
    context_id     uuid NOT NULL REFERENCES contexts(id) ON DELETE CASCADE,
    cost           bigint NOT NULL CHECK (cost > 0),
    max_claims     integer CHECK (max_claims IS NULL OR max_claims > 0),
    claimed_count  integer NOT NULL DEFAULT 0,
    active         boolean NOT NULL DEFAULT true,
    sealed_body    bytea NOT NULL,
    created_at     timestamptz NOT NULL DEFAULT now(),
    updated_at     timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX rewards_context ON rewards (context_id);

CREATE TABLE redemptions (
    id             uuid PRIMARY KEY,
    context_id     uuid NOT NULL REFERENCES contexts(id) ON DELETE CASCADE,
    reward_id      uuid NOT NULL REFERENCES rewards(id) ON DELETE CASCADE,
    cost           bigint NOT NULL,
    status         text NOT NULL DEFAULT 'claimed' CHECK (status IN ('claimed', 'fulfilled', 'declined')),
    sealed_body    bytea,
    sealed_reason  bytea,
    created_at     timestamptz NOT NULL DEFAULT now(),
    resolved_at    timestamptz
);
CREATE INDEX redemptions_context ON redemptions (context_id, created_at DESC);

-- The ledger -----------------------------------------------------------------
-- Append-only. contexts.balance is the running sum, updated in the same
-- transaction as every insert here.

CREATE TABLE ledger (
    id               uuid PRIMARY KEY,
    context_id       uuid NOT NULL REFERENCES contexts(id) ON DELETE CASCADE,
    delta            bigint NOT NULL,
    reason           text NOT NULL CHECK (reason IN
                     ('completion', 'period_success', 'period_fail', 'redemption', 'void', 'refund', 'manual')),
    ref_id           uuid,
    sealed_note      bytea,
    idempotency_key  text UNIQUE,
    created_at       timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ledger_context ON ledger (context_id, created_at DESC);

-- Aftercare check-ins.
CREATE TABLE checkins (
    id           uuid PRIMARY KEY,
    context_id   uuid NOT NULL REFERENCES contexts(id) ON DELETE CASCADE,
    account_id   uuid NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    sealed_body  bytea NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX checkins_context ON checkins (context_id, created_at DESC);

-- Blob relay -------------------------------------------------------------------
-- Deliberately unlinked: no account, no context. Ids and tokens are stored
-- only as hashes, so a database dump can't fetch or delete anything.

CREATE TABLE blob_tickets (
    ticket_hash  bytea PRIMARY KEY,
    expires_at   timestamptz NOT NULL
);

CREATE TABLE blobs (
    id_hash            bytea PRIMARY KEY,
    delete_token_hash  bytea NOT NULL,
    size               integer NOT NULL,
    created_at         date NOT NULL DEFAULT current_date,
    expires_at         timestamptz NOT NULL
);
CREATE INDEX blobs_expiry ON blobs (expires_at);

-- Per-account daily ticket counter (for rate limiting only).
CREATE TABLE blob_quota (
    account_id  uuid NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    day         date NOT NULL,
    issued      integer NOT NULL DEFAULT 0,
    PRIMARY KEY (account_id, day)
);

-- Safety ---------------------------------------------------------------------

CREATE TABLE reports (
    id                   uuid PRIMARY KEY,
    reporter_id          uuid REFERENCES accounts(id) ON DELETE SET NULL,
    reported_id          uuid REFERENCES accounts(id) ON DELETE SET NULL,
    reported_username    text,
    category             text NOT NULL,
    -- Evidence the reporter chose to share, HPKE-sealed to the moderation key.
    sealed_evidence      bytea,
    status               text NOT NULL DEFAULT 'open' CHECK (status IN ('open', 'actioned', 'dismissed')),
    created_at           timestamptz NOT NULL DEFAULT now(),
    resolved_at          timestamptz,
    resolved_by          text
);
CREATE INDEX reports_open ON reports (created_at) WHERE status = 'open';

-- Notices shown to an account once (e.g. "a partner left a context").
CREATE TABLE notices (
    id          uuid PRIMARY KEY,
    account_id  uuid NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    kind        text NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX notices_account ON notices (account_id);

CREATE TABLE admin_audit (
    id          uuid PRIMARY KEY,
    admin_sub   text NOT NULL,
    action      text NOT NULL,
    target      text,
    details     jsonb,
    created_at  timestamptz NOT NULL DEFAULT now()
);
