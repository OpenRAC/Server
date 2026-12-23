package com.openrac.common.database.telemetry;

import com.openrac.common.database.Sql;

/**
 * The telemetry_cursor table, which holds one row. It moves in the transaction that stores the events.
 */

public final class TelemetryCursorDao {
    private final Sql sql;

    /**
     * @param sql The transaction, or the pool for reads.
     */

    public TelemetryCursorDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @return The last event stored.
     */

    public TelemetryCursorRow find() {
        return sql.queryOne("SELECT boot, last_seq FROM telemetry_cursor WHERE id = 1", row -> new TelemetryCursorRow(row.getString(1), row.getLong(2)));
    }

    /**
     * @param cursor The last event stored.
     */

    public void update(TelemetryCursorRow cursor) {
        sql.update("UPDATE telemetry_cursor SET boot = ?, last_seq = ? WHERE id = 1", cursor.boot(), cursor.sequence());
    }
}
