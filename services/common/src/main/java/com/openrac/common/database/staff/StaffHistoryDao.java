package com.openrac.common.database.staff;

import com.openrac.common.database.Sql;

import java.util.List;

/**
 * The staff_history table. It outlives the roles and the accounts it describes.
 */

public final class StaffHistoryDao {
    private final Sql sql;

    /**
     * @param sql The transaction, or the pool for reads.
     */

    public StaffHistoryDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param change A change of a role.
     */

    public void insert(StaffHistoryRow change) {
        sql.update("INSERT INTO staff_history(account_id, actor, role_name, scopes, expires, happened) VALUES (?, ?, ?, ?, ?, ?)",
                change.account(), change.actor(), change.role(), change.scopes(), change.expires(), change.time());
    }

    /**
     * @param account An account.
     * @param limit The most rows.
     * @param offset How many rows to skip.
     * @return The changes of its role, newest first.
     */

    public List<StaffHistoryRow> findByAccount(long account, int limit, int offset) {
        return sql.queryAll("""
                SELECT account_id, actor, role_name, scopes, expires, happened FROM staff_history WHERE account_id = ?
                ORDER BY id DESC LIMIT ? OFFSET ?
                """, row -> new StaffHistoryRow(row.getLong(1), row.getString(2), row.getString(3), row.getString(4), row.getLong(5),
                        row.getLong(6)), account, limit, offset);
    }
}
