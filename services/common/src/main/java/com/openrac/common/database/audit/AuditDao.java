package com.openrac.common.database.audit;

import com.openrac.common.database.Sql;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/**
 * The admin_audit table. Rows are only ever added, and a trigger refuses the rest.
 */

public final class AuditDao {
    private final Sql sql;

    /**
     * @param sql The transaction of the audited change, or the pool.
     */

    public AuditDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param row An entry about to be stored.
     */

    public void insert(AuditRow row) {
        sql.update("INSERT INTO admin_audit(happened, actor, action, target, reason, result, client_ip) VALUES (?, ?, ?, ?, ?, ?, ?)",
                row.time(), row.actor(), row.action(), row.target(), row.reason(), row.result(), row.ip());
    }

    /**
     * Seeks below an id rather than counting rows, since reading the audit can add to it.
     * @param actor The actor to match, empty for any.
     * @param action The action to match, empty for any.
     * @param target The target to match, empty for any.
     * @param since The earliest time in milliseconds.
     * @param before Only entries with a lower id.
     * @param limit The most rows.
     * @return Matching entries, newest first.
     */

    public List<AuditRow> findAll(String actor, String action, String target, long since, long before, int limit) {
        return sql.queryAll("""
                SELECT * FROM admin_audit WHERE (? = '' OR actor = ?) AND (? = '' OR action = ?) AND (? = '' OR target = ?) AND happened >= ?
                AND id < ? ORDER BY id DESC LIMIT ?
                """, AuditDao::read, actor, actor, action, action, target, target, since, before, limit);
    }

    /**
     * @param target The target to match.
     * @param action The action to match.
     * @param limit The most rows.
     * @return Matching entries that succeeded, newest first.
     */

    public List<AuditRow> findSuccessful(String target, String action, int limit) {
        return sql.queryAll("SELECT * FROM admin_audit WHERE target = ? AND action = ? AND result = 'OK' ORDER BY id DESC LIMIT ?",
                AuditDao::read, target, action, limit);
    }

    /**
     * @param row The result, at the row.
     * @return The entry.
     */

    private static AuditRow read(ResultSet row) throws SQLException {
        return new AuditRow(row.getLong("id"), row.getLong("happened"), row.getString("actor"), row.getString("action"), row.getString("target"),
                row.getString("reason"), row.getString("result"), row.getString("client_ip"));
    }
}
