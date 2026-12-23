-- Commit the consumer position with the evidence and its aggregates.
CREATE TABLE telemetry_cursor (
    id INT PRIMARY KEY CHECK (id = 1),
    boot TEXT NOT NULL,
    last_seq BIGINT NOT NULL
);
INSERT INTO telemetry_cursor VALUES (1, '', 0);
