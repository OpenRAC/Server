-- A migrated player keeps the same id, including every stats foreign key.
ALTER TABLE accounts ALTER COLUMN password_hash DROP NOT NULL;
ALTER TABLE accounts ADD COLUMN player_key TEXT UNIQUE;
ALTER TABLE accounts ADD CONSTRAINT account_auth CHECK ((password_hash IS NULL) <> (player_key IS NULL));

CREATE TABLE identity_log (
    sequence_number BIGINT PRIMARY KEY,
    entry TEXT NOT NULL
);
