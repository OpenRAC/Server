-- Rows without an admission mask retain their original scoring rules.
CREATE TABLE result_weights (
    match_id UUID PRIMARY KEY REFERENCES signed_results(match_id) ON DELETE CASCADE,
    young_slots INTEGER NOT NULL
);
