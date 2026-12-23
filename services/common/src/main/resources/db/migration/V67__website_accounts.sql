CREATE TABLE web_credentials (
    account_id BIGINT PRIMARY KEY REFERENCES accounts(id) ON DELETE CASCADE,
    password_hash TEXT NOT NULL
);
CREATE TABLE web_codes (
    account_id BIGINT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    code_hash TEXT NOT NULL,
    PRIMARY KEY(account_id, code_hash)
);
CREATE TABLE web_sessions (
    token_hash TEXT PRIMARY KEY,
    id TEXT UNIQUE NOT NULL,
    account_id BIGINT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    method TEXT NOT NULL,
    issued BIGINT NOT NULL,
    expires BIGINT NOT NULL
);
CREATE INDEX web_sessions_account ON web_sessions(account_id);
CREATE INDEX web_sessions_expiry ON web_sessions(expires);
CREATE TABLE web_profiles (
    account_id BIGINT PRIMARY KEY REFERENCES accounts(id) ON DELETE CASCADE,
    profile TEXT NOT NULL,
    last_seen TEXT NOT NULL,
    matches TEXT NOT NULL,
    leaderboards BOOLEAN NOT NULL,
    bio TEXT NOT NULL
);
CREATE TABLE web_holds (
    name TEXT PRIMARY KEY,
    account_id BIGINT NOT NULL,
    until_seconds BIGINT NOT NULL
);
CREATE TABLE staff_policy (
    account_id BIGINT PRIMARY KEY REFERENCES admin_roles(account_id) ON DELETE CASCADE,
    scopes TEXT NOT NULL,
    expires BIGINT NOT NULL
);
CREATE TABLE staff_history (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    account_id BIGINT NOT NULL,
    actor TEXT NOT NULL,
    role_name TEXT,
    scopes TEXT NOT NULL,
    expires BIGINT NOT NULL,
    happened BIGINT NOT NULL
);
CREATE INDEX staff_history_account ON staff_history(account_id, id);
INSERT INTO staff_history(account_id, actor, role_name, scopes, expires, happened)
    SELECT account_id, 'LEGACY', role_name, '', 0, granted_at FROM admin_roles;
CREATE TABLE player_appeals (
    id TEXT PRIMARY KEY,
    ban_id TEXT NOT NULL UNIQUE,
    actor BIGINT NOT NULL,
    issued BIGINT NOT NULL,
    message TEXT NOT NULL,
    decision TEXT,
    decided BIGINT,
    reviewer BIGINT
);
