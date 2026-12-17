-- Admin panel sessions (OIDC via id.loveh.art). Tokens stored as hashes.
CREATE TABLE admin_sessions (
    token_hash  bytea PRIMARY KEY,
    admin_sub   text NOT NULL,
    admin_name  text,
    expires_at  timestamptz NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now()
);

-- Push tokens for content-free "something happened" notifications.
CREATE TABLE push_tokens (
    session_id  uuid PRIMARY KEY REFERENCES sessions(id) ON DELETE CASCADE,
    provider    text NOT NULL CHECK (provider IN ('fcm', 'apns', 'unifiedpush')),
    token       text NOT NULL,
    updated_at  timestamptz NOT NULL DEFAULT now()
);
