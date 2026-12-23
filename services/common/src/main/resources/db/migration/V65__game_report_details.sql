-- The game uses a positive integer handle. Evidence and decisions stay with the API report.
CREATE TABLE game_report_details (
    case_number INTEGER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    report_id TEXT NOT NULL UNIQUE REFERENCES player_reports(id) ON DELETE CASCADE,
    group_hash TEXT NOT NULL,
    detail TEXT NOT NULL
);
CREATE INDEX report_group_hash ON game_report_details(group_hash);
