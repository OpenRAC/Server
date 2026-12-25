-- Every online game has a ladder of its own. The hub writes all of them again from signed_results
-- when it starts, so the old table has nothing to keep.
DROP TABLE verified_rankings;
CREATE TABLE verified_rankings (
    account_id BIGINT NOT NULL,
    points INTEGER NOT NULL,
    games INTEGER NOT NULL,
    wins INTEGER NOT NULL,
    kills INTEGER NOT NULL,
    deaths INTEGER NOT NULL,
    suicides INTEGER NOT NULL,
    partials INTEGER NOT NULL,
    played_ms BIGINT NOT NULL,
    family TEXT NOT NULL DEFAULT 'rac3-60-1',
    PRIMARY KEY (account_id, family)
);
CREATE INDEX verified_rankings_points ON verified_rankings (family, points DESC, account_id);
