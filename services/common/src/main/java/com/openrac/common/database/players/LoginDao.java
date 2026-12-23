package com.openrac.common.database.players;

import com.openrac.common.database.Sql;

import java.util.List;

/**
 * The sessions table as staff see it: when an account logged in, never its tokens.
 */

public final class LoginDao {
    private final Sql sql;

    /**
     * @param sql The transaction, or the pool.
     */

    public LoginDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param account An account.
     * @param limit The most rows.
     * @return Its logins that have not been swept yet, newest first.
     */

    public List<LoginRow> findByAccount(long account, int limit) {
        return sql.queryAll("SELECT created_at, expires_at FROM sessions WHERE account_id = ? ORDER BY created_at DESC LIMIT ?",
                row -> new LoginRow(row.getTimestamp(1).toInstant(), row.getTimestamp(2).toInstant()), account, limit);
    }
}
