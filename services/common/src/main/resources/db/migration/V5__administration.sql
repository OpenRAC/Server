-- All administrative deadlines and sample boundaries use Unix milliseconds.
CREATE TABLE admin_roles (
    account_id BIGINT PRIMARY KEY REFERENCES accounts(id) ON DELETE CASCADE,
    role_name TEXT NOT NULL CHECK (role_name IN ('OWNER', 'ADMIN', 'MODERATOR', 'VIEWER')),
    password_hash TEXT,
    granted_at BIGINT NOT NULL
);
CREATE TABLE admin_totp (
    account_id BIGINT PRIMARY KEY REFERENCES accounts(id) ON DELETE CASCADE,
    sealed_seed TEXT NOT NULL,
    last_step BIGINT NOT NULL
);
CREATE TABLE admin_recovery_codes (
    account_id BIGINT NOT NULL REFERENCES admin_totp(account_id) ON DELETE CASCADE,
    code_hash TEXT NOT NULL,
    PRIMARY KEY(account_id, code_hash)
);
CREATE TABLE admin_sessions (
    token_hash TEXT PRIMARY KEY,
    account_id BIGINT NOT NULL REFERENCES admin_roles(account_id) ON DELETE CASCADE,
    issued BIGINT NOT NULL,
    touched BIGINT NOT NULL
);
CREATE INDEX admin_sessions_account ON admin_sessions(account_id);
CREATE TABLE admin_audit (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    happened BIGINT NOT NULL,
    actor TEXT NOT NULL,
    action TEXT NOT NULL,
    target TEXT NOT NULL,
    reason TEXT NOT NULL,
    result TEXT NOT NULL,
    client_ip TEXT NOT NULL
);
CREATE INDEX admin_audit_actor ON admin_audit(actor, happened);
CREATE INDEX admin_audit_target ON admin_audit(target, happened);

CREATE TABLE bans (
    id TEXT PRIMARY KEY,
    target TEXT NOT NULL CHECK (target IN ('ACCOUNT', 'PLAYER_KEY', 'IP')),
    subject TEXT NOT NULL,
    reason TEXT NOT NULL,
    actor BIGINT NOT NULL,
    issued BIGINT NOT NULL,
    expires BIGINT NOT NULL,
    revoked BIGINT
);
CREATE INDEX bans_active ON bans(subject, expires);
CREATE TABLE mutes (
    id TEXT PRIMARY KEY,
    account_id BIGINT NOT NULL,
    chat BOOLEAN NOT NULL,
    voice BOOLEAN NOT NULL,
    reason TEXT NOT NULL,
    actor BIGINT NOT NULL,
    issued BIGINT NOT NULL,
    expires BIGINT NOT NULL,
    CHECK (chat OR voice)
);
CREATE INDEX mutes_active ON mutes(account_id, expires);
CREATE TABLE player_notes (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    account_id BIGINT NOT NULL,
    actor BIGINT NOT NULL,
    issued BIGINT NOT NULL,
    note TEXT NOT NULL
);
CREATE INDEX player_notes_account ON player_notes(account_id, issued);
CREATE TABLE admin_settings (
    id INT PRIMARY KEY CHECK (id = 1),
    motd TEXT NOT NULL DEFAULT '',
    signups_open BOOLEAN NOT NULL DEFAULT TRUE,
    maintenance BOOLEAN NOT NULL DEFAULT FALSE,
    maintenance_message TEXT NOT NULL DEFAULT '',
    max_players INT NOT NULL DEFAULT 0,
    max_rooms INT NOT NULL DEFAULT 0
);
INSERT INTO admin_settings(id) VALUES (1);

CREATE TABLE telemetry_minute (
    bucket BIGINT NOT NULL,
    metric TEXT NOT NULL,
    dimension TEXT NOT NULL,
    label TEXT NOT NULL,
    total DOUBLE PRECISION NOT NULL,
    samples BIGINT NOT NULL,
    peak DOUBLE PRECISION NOT NULL,
    PRIMARY KEY(metric, dimension, bucket, label)
);
CREATE TABLE telemetry_hour AS SELECT * FROM telemetry_minute WHERE FALSE;
ALTER TABLE telemetry_hour ALTER COLUMN metric SET NOT NULL;
ALTER TABLE telemetry_hour ALTER COLUMN dimension SET NOT NULL;
ALTER TABLE telemetry_hour ALTER COLUMN bucket SET NOT NULL;
ALTER TABLE telemetry_hour ALTER COLUMN label SET NOT NULL;
ALTER TABLE telemetry_hour ADD PRIMARY KEY(metric, dimension, bucket, label);
CREATE TABLE telemetry_events (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    happened BIGINT NOT NULL,
    server_id INT NOT NULL,
    room TEXT NOT NULL,
    account_id BIGINT NOT NULL,
    session_id INT NOT NULL,
    event_type TEXT NOT NULL,
    reason TEXT NOT NULL,
    channel TEXT NOT NULL,
    amount BIGINT NOT NULL,
    round_no INT NOT NULL
);
CREATE INDEX telemetry_events_time ON telemetry_events(happened);
CREATE INDEX telemetry_events_player ON telemetry_events(account_id, happened);
CREATE INDEX telemetry_events_room ON telemetry_events(server_id, room, happened);
CREATE TABLE player_activity (
    account_id BIGINT NOT NULL,
    day_start BIGINT NOT NULL,
    disc TEXT NOT NULL,
    version TEXT NOT NULL,
    mods TEXT NOT NULL,
    first_seen BIGINT NOT NULL,
    last_seen BIGINT NOT NULL,
    PRIMARY KEY(account_id, day_start, disc, version, mods)
);
CREATE TABLE match_history (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    server_id INT NOT NULL,
    server_name TEXT NOT NULL,
    region TEXT NOT NULL,
    room TEXT NOT NULL,
    family TEXT NOT NULL,
    map INT NOT NULL,
    mode INT NOT NULL,
    started BIGINT NOT NULL,
    ended BIGINT NOT NULL,
    participants TEXT NOT NULL
);
CREATE INDEX match_history_ended ON match_history(ended);
