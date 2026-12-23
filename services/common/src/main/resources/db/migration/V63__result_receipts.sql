-- A retry increments one counter. Deletion removes even conflicting signature references.
CREATE TABLE result_receipts (
    match_id UUID NOT NULL REFERENCES signed_results(match_id) ON DELETE CASCADE,
    source VARCHAR(8) NOT NULL CHECK (source IN ('SERVER', 'PLAYER')),
    status VARCHAR(12) NOT NULL CHECK (status IN ('STORED', 'DUPLICATE', 'CONFLICT')),
    issuer CHAR(64) NOT NULL,
    signature CHAR(128) NOT NULL,
    first_ms BIGINT NOT NULL,
    last_ms BIGINT NOT NULL,
    deliveries BIGINT NOT NULL,
    PRIMARY KEY (match_id, source, status, signature)
);
