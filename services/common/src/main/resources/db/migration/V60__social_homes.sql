-- Each row is an authenticated ciphertext, including pending replication work.
CREATE TABLE social_home (
    slot TEXT PRIMARY KEY CHECK (length(slot) BETWEEN 64 AND 130),
    sealed TEXT NOT NULL CHECK (length(sealed) BETWEEN 48 AND 524288)
);
