-- One result per server-issued UUID even across key rotations and player uploads.
CREATE TABLE signed_results (
    match_id UUID PRIMARY KEY,
    issuer CHAR(64) NOT NULL,
    ended_ms BIGINT NOT NULL,
    envelope BYTEA NOT NULL CHECK (octet_length(envelope) BETWEEN 1 AND 2048)
);
CREATE INDEX signed_results_by_end ON signed_results (ended_ms, match_id);

-- A tombstone contains no envelope, name, device, address or credential.
CREATE TABLE result_tombstones (match_id UUID PRIMARY KEY);
CREATE TABLE result_deletions (account_id BIGINT PRIMARY KEY);

-- Rebuilt solely from signed_results. The historical ladder remains independently writable.
CREATE TABLE verified_rankings (
    account_id BIGINT PRIMARY KEY,
    points INTEGER NOT NULL,
    games INTEGER NOT NULL,
    wins INTEGER NOT NULL,
    kills INTEGER NOT NULL,
    deaths INTEGER NOT NULL,
    suicides INTEGER NOT NULL,
    partials INTEGER NOT NULL,
    played_ms BIGINT NOT NULL
);
CREATE INDEX verified_rankings_points ON verified_rankings (points DESC, account_id);
