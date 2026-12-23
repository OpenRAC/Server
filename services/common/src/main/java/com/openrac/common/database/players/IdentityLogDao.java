package com.openrac.common.database.players;

import com.openrac.common.database.Sql;

import java.util.List;

/**
 * The identity_log table: every signed claim, rename and recovery, in the hub's order.
 */

public final class IdentityLogDao {
    private final Sql sql;

    /**
     * @param sql The transaction, or the pool.
     */

    public IdentityLogDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param text A part of the entries to find.
     * @return The entries that hold it, oldest first.
     */

    public List<String> findContaining(String text) {
        return sql.queryAll("SELECT entry FROM identity_log WHERE position(? IN entry) > 0 ORDER BY sequence_number", row -> row.getString(1), text);
    }
}
