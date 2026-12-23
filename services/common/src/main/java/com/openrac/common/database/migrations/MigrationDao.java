package com.openrac.common.database.migrations;

import com.openrac.common.database.Sql;

/**
 * The migration history, repaired before Flyway reads it. Two releases used V69: one for the result
 * weights, one for the name reservations. The weights are V70 today.
 */

public final class MigrationDao {
    private final Sql sql;

    /**
     * Creates the Dao.
     * @param sql The runner on the pool.
     */

    public MigrationDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * Renumbers an early weights migration, keeping its checksum, installation time and rank.
     * Flyway validates everything else.
     */

    public void renumberWeights() {
        sql.update("""
                UPDATE flyway_schema_history SET version = '70', script = 'V70__result_weights.sql'
                WHERE version = '69' AND script = 'V69__result_weights.sql' AND description = 'result weights'
                  AND type = 'SQL' AND success AND checksum = 268451612
                  AND NOT EXISTS (SELECT 1 FROM flyway_schema_history WHERE version = '70')
                """);
    }

    /**
     * Also true after a renumbering that stopped before Flyway could apply the reservations.
     * @return Whether the weights are in without the reservations that now come before them.
     */

    public boolean isMissingReservations() {
        return sql.queryOne("""
                SELECT EXISTS (SELECT 1 FROM flyway_schema_history WHERE version = '70' AND success
                    AND script = 'V70__result_weights.sql' AND checksum = 268451612)
                  AND NOT EXISTS (SELECT 1 FROM flyway_schema_history WHERE version = '69')
                """, row -> row.getBoolean(1));
    }

    /**
     * @return Whether any migration ran here before. A fresh database has no history.
     */

    public boolean hasHistory() {
        return sql.queryOne("SELECT to_regclass('flyway_schema_history') IS NOT NULL", row -> row.getBoolean(1));
    }
}
