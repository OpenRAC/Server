-- One observation per existing event id. The normal telemetry sweep also retires
-- the attachment and reporter linkage. Older events have no invented provenance.
ALTER TABLE telemetry_events ADD COLUMN registration TEXT NOT NULL DEFAULT '';
ALTER TABLE telemetry_events ADD COLUMN fair_source TEXT NOT NULL DEFAULT '';
ALTER TABLE telemetry_events ADD COLUMN fair_evidence TEXT;
ALTER TABLE telemetry_events ADD COLUMN reporter BIGINT NOT NULL DEFAULT 0;
ALTER TABLE telemetry_events ADD COLUMN report_weight DOUBLE PRECISION NOT NULL DEFAULT 0;
ALTER TABLE telemetry_events ADD COLUMN verdict TEXT NOT NULL DEFAULT 'PENDING';
ALTER TABLE telemetry_events ADD COLUMN reviewer BIGINT;
CREATE INDEX fair_timeline ON telemetry_events(fair_source, id);
CREATE INDEX fair_subject ON telemetry_events(registration, account_id);
CREATE INDEX fair_reporter ON telemetry_events(registration, reporter);

-- A server id is only unique within one hub boot. Never inherit a prior
-- registration's reputation when the numeric id is reused.
CREATE TABLE fair_matches (
    registration TEXT NOT NULL,
    account_id BIGINT NOT NULL,
    happened BIGINT NOT NULL
);
CREATE INDEX fair_matches_player ON fair_matches(registration, account_id);
CREATE INDEX fair_matches_time ON fair_matches(happened);
