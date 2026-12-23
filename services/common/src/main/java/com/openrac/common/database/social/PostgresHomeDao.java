package com.openrac.common.database.social;

import com.openrac.common.database.Sql;

import java.util.List;

/**
 * Social homes in PostgreSQL.
 */

public final class PostgresHomeDao implements HomeDao {
    private final Sql sql;

    /**
     * Creates the Dao.
     * @param sql The runner on the pool.
     */

    public PostgresHomeDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @return Every sealed record.
     */

    @Override
    public List<HomeRow> findAll() {
        return sql.queryAll("SELECT slot, sealed FROM social_home", row -> new HomeRow(row.getString(1), row.getString(2)));
    }

    /**
     * Writes records that belong together in one transaction, replacing older ones in the same slots.
     * @param rows The records.
     */

    @Override
    public void saveAll(List<HomeRow> rows) {
        sql.transaction(transaction -> rows.forEach(row -> transaction.update("""
                INSERT INTO social_home (slot, sealed) VALUES (?, ?)
                ON CONFLICT (slot) DO UPDATE SET sealed = EXCLUDED.sealed
                """, row.slot(), row.sealed())));
    }
}
