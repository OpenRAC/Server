package com.openrac.common.database.staff;

import com.openrac.common.database.Sql;

/**
 * The admin_sessions table. Sessions are found by the hash of their token, never the token itself.
 */

public final class StaffSessionDao {
    private final Sql sql;

    /**
     * @param sql The transaction, or the pool.
     */

    public StaffSessionDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param tokenHash The hash of a session's token.
     * @param issuedAfter Older sessions have ended.
     * @param touchedAfter Sessions idle since then have ended.
     * @param now The time to check the appointment against.
     * @return The operator, or null when the session or the role has ended, or a key took the account over since.
     */

    public StaffSessionRow find(String tokenHash, long issuedAfter, long touchedAfter, long now) {
        return sql.queryOne("""
                SELECT a.id, a.name, r.role_name, s.token_hash FROM admin_sessions s
                JOIN admin_roles r ON s.account_id = r.account_id JOIN accounts a ON a.id = s.account_id
                LEFT JOIN staff_policy p ON p.account_id = a.id
                WHERE s.token_hash = ? AND s.issued > ? AND s.touched > ?
                AND (p.expires IS NULL OR p.expires = 0 OR p.expires > ?)
                AND (a.player_key IS NULL OR s.launcher)
                """, row -> new StaffSessionRow(row.getLong(1), row.getString(2), row.getString(3), row.getString(4)),
                tokenHash, issuedAfter, touchedAfter, now);
    }

    /**
     * @param tokenHash The hash of the new session's token.
     * @param account The operator.
     * @param launcher Whether the launcher's key signed for it.
     * @param now When it starts.
     */

    public void insert(String tokenHash, long account, boolean launcher, long now) {
        sql.update("INSERT INTO admin_sessions (token_hash, account_id, issued, touched, launcher) VALUES (?, ?, ?, ?, ?)", tokenHash, account, now, now, launcher);
    }

    /**
     * Notes that a session is in use, which postpones its idle end.
     * @param tokenHash The hash of the session's token.
     * @param now When it was used.
     */

    public void touch(String tokenHash, long now) {
        sql.update("UPDATE admin_sessions SET touched = ? WHERE token_hash = ?", now, tokenHash);
    }

    /**
     * @param tokenHash The hash of the ending session's token.
     */

    public void delete(String tokenHash) {
        sql.update("DELETE FROM admin_sessions WHERE token_hash = ?", tokenHash);
    }

    /**
     * @param account The operator whose sessions all end.
     */

    public void deleteByAccount(long account) {
        sql.update("DELETE FROM admin_sessions WHERE account_id = ?", account);
    }

    /**
     * @param issuedBefore Sessions as old have ended.
     * @param touchedBefore Sessions idle since then have ended.
     */

    public void deleteExpired(long issuedBefore, long touchedBefore) {
        sql.update("DELETE FROM admin_sessions WHERE issued <= ? OR touched <= ?", issuedBefore, touchedBefore);
    }
}
