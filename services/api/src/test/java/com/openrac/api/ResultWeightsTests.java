package com.openrac.api;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.hub.indexer.Ingest;

import java.util.Map;
import java.util.UUID;

/** The embedded API creates its own copy of the signed result schema. */
@DisplayName("Local result weights")
class ResultWeightsTests {
    @Test
    @DisplayName("Only new results have masks and deleting the result also removes the mask")
    void migration() {
        try (Storage storage = new Storage("", "", "")) {
            UUID old = UUID.randomUUID();
            UUID current = UUID.randomUUID();
            for (UUID id : new UUID[]{old, current})
                storage.sql.update("INSERT INTO signed_results VALUES (?, ?, ?, ?)", id, "a".repeat(64), 1L, new byte[]{1});
            Assertions.assertTrue(Ingest.weights(storage.sql).isEmpty());
            storage.sql.update("INSERT INTO result_weights VALUES (?, ?)", current, 1 << 23);
            Assertions.assertEquals(Map.of(current, 1 << 23), Ingest.weights(storage.sql));
            storage.sql.update("DELETE FROM signed_results WHERE match_id = ?", current);
            Assertions.assertTrue(Ingest.weights(storage.sql).isEmpty());
        }
    }
}
