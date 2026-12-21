-- Cache signed snapshots, never a second table of enforcement decisions.
-- Removing an issuer clears its data but preserves the serial against replay.
CREATE TABLE ban_list_subscriptions (
    issuer TEXT PRIMARY KEY,
    source_url TEXT,
    signing_key TEXT,
    generation BIGINT NOT NULL DEFAULT 1,
    serial BIGINT NOT NULL DEFAULT 0 CHECK (serial >= 0),
    document TEXT,
    etag TEXT,
    last_fetch BIGINT,
    last_success BIGINT,
    outcome TEXT NOT NULL DEFAULT 'PENDING'
);

CREATE TABLE ban_list_exceptions (
    issuer TEXT NOT NULL REFERENCES ban_list_subscriptions(issuer),
    account_root TEXT NOT NULL,
    PRIMARY KEY (issuer, account_root)
);

-- A compromised pin must not return under another issuer or after restart.
CREATE TABLE ban_list_revocations (
    signing_key TEXT PRIMARY KEY,
    revoked BIGINT NOT NULL
);
