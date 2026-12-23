-- Only mutually confirmed relationships belong here. Bind both historical ids before import.
CREATE TABLE legacy_friendships (
    first_id BIGINT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    second_id BIGINT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    PRIMARY KEY (first_id, second_id),
    CHECK (first_id < second_id)
);
