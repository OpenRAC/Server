-- Empty scope is the existing hub-wide policy. Local rules use the stable region scope.
ALTER TABLE bans DROP CONSTRAINT bans_target_check;
ALTER TABLE bans ADD CONSTRAINT bans_target_check CHECK (target IN ('ACCOUNT','PLAYER_KEY','IP','IP_PREFIX','DEVICE'));
ALTER TABLE bans ADD COLUMN server_scope TEXT NOT NULL DEFAULT '';
ALTER TABLE mutes ADD COLUMN server_scope TEXT NOT NULL DEFAULT '';
CREATE TABLE server_roles (
    server_scope TEXT NOT NULL,
    account_id BIGINT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    role_name TEXT NOT NULL CHECK (role_name IN ('OWNER','ADMIN')),
    PRIMARY KEY(server_scope, account_id)
);
CREATE TABLE game_actions (
    id TEXT PRIMARY KEY,
    happened BIGINT NOT NULL,
    result TEXT NOT NULL
);
CREATE TABLE player_reports (
    id TEXT PRIMARY KEY,
    server_scope TEXT NOT NULL,
    reporter BIGINT NOT NULL,
    subject BIGINT NOT NULL,
    reporter_session INTEGER NOT NULL,
    subject_session INTEGER NOT NULL,
    room TEXT NOT NULL,
    reason TEXT NOT NULL,
    issued BIGINT NOT NULL,
    evidence TEXT NOT NULL,
    fingerprint TEXT NOT NULL UNIQUE
);
CREATE TABLE ban_appeals (
    id TEXT PRIMARY KEY,
    ban_id TEXT NOT NULL REFERENCES bans(id),
    actor BIGINT NOT NULL,
    issued BIGINT NOT NULL,
    message TEXT NOT NULL,
    decision TEXT,
    decided BIGINT,
    reviewer BIGINT
);
CREATE INDEX report_expiry ON player_reports(issued);
CREATE INDEX game_action_expiry ON game_actions(happened);
