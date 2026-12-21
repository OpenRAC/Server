-- A result can arrive after the evidence or disappear on account deletion.
ALTER TABLE telemetry_events ADD COLUMN result_id UUID;
