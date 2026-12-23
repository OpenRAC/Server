package com.openrac.common.database.accounts;

import com.openrac.common.database.Sql;

import java.sql.Timestamp;
import java.time.Instant;

/**
 * Login sessions in PostgreSQL.
 */

public final class PostgresSessionDao implements SessionDao {
    private final Sql sql;

    /**
     * Creates the Dao.
     * @param sql The runner on the pool, or inside a transaction.
     */

    public PostgresSessionDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * Starts a session.
     * @param tokenHash The hash of the session's token.
     * @param accountId The account it belongs to.
     * @param expires When the token stops working.
     */

    @Override
    public void insert(String tokenHash, long accountId, Instant expires) {
        sql.update("INSERT INTO sessions (token_hash, account_id, expires_at) VALUES (?, ?, ?)", tokenHash, accountId, Timestamp.from(expires));
    }

    /**
     * @param tokenHash The hash of a session's token.
     * @param now The time to check expiry against.
     * @return The session's account, or null when the token is unknown or expired.
     */

    @Override
    public AccountRow findAccount(String tokenHash, Instant now) {
        return sql.queryOne("""
                SELECT a.id, a.name, a.password_hash FROM sessions s JOIN accounts a ON a.id = s.account_id
                WHERE s.token_hash = ? AND s.expires_at > ?
                """, PostgresAccountDao::readRow, tokenHash, Timestamp.from(now));
    }

    /**
     * Ends a session.
     * @param tokenHash The hash of the session's token.
     */

    @Override
    public void delete(String tokenHash) {
        sql.update("DELETE FROM sessions WHERE token_hash = ?", tokenHash);
    }

    /**
     * Forgets every expired session.
     * @param now The time to check expiry against.
     */

    @Override
    public void deleteExpired(Instant now) {
        sql.update("DELETE FROM sessions WHERE expires_at <= ?", Timestamp.from(now));
    }
}
