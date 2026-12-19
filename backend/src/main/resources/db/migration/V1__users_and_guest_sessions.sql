CREATE TABLE users (
    id uuid PRIMARY KEY,
    nickname varchar(20) NOT NULL CHECK (nickname COLLATE "C" ~ '^[A-Za-z0-9_-]{3,20}$'),
    created_at timestamptz NOT NULL,
    last_seen_at timestamptz NOT NULL CHECK (last_seen_at >= created_at)
);

CREATE TABLE guest_sessions (
    nickname_key varchar(20) PRIMARY KEY
        CHECK (nickname_key COLLATE "C" ~ '^[a-z0-9_-]{3,20}$'),
    token_hash bytea NOT NULL UNIQUE CHECK (octet_length(token_hash) = 32),
    user_id uuid NOT NULL UNIQUE REFERENCES users (id),
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL CHECK (expires_at > created_at),
    revoked_at timestamptz CHECK (revoked_at >= created_at)
);
