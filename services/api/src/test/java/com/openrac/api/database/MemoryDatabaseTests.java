package com.openrac.api.database;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.database.Sql;
import com.openrac.common.database.results.PostgresResultDao;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The tables an API without PostgreSQL creates for itself.
 */

@DisplayName("Memory database")
class MemoryDatabaseTests {
    private static final int WEIGHTS = 1 << 23;
    private final Storage storage = new Storage("", "", "");
    private final Sql sql = storage.getSql();

    @AfterEach
    void close() {
        storage.close();
    }

    @Test
    @DisplayName("Only new results have masks and deleting the result also removes the mask")
    void testResultWeights() {
        UUID old = UUID.randomUUID();
        UUID current = UUID.randomUUID();
        for (UUID id : List.of(old, current)) sql.update("INSERT INTO signed_results VALUES (?, ?, ?, ?)", id, "a".repeat(64), 1L, new byte[]{1});

        Assertions.assertTrue(new PostgresResultDao(sql).findWeights().isEmpty());
        sql.update("INSERT INTO result_weights VALUES (?, ?)", current, WEIGHTS);
        Assertions.assertEquals(Map.of(current, WEIGHTS), new PostgresResultDao(sql).findWeights());
        sql.update("DELETE FROM signed_results WHERE match_id = ?", current);
        Assertions.assertTrue(new PostgresResultDao(sql).findWeights().isEmpty());
    }
}
