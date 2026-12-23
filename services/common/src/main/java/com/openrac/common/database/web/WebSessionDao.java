package com.openrac.common.database.web;

import com.openrac.common.database.Sql;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/**
 * The website sessions, kept apart from the staff sessions.
 */

public final class WebSessionDao {
    private static final String COLUMNS = "token_hash, id, account_id, method, issued, expires";
    private final Sql sql;

    /**
     * @param sql The runner on the pool or inside a transaction.
     */

    public WebSessionDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param tokenHash The digest of a bearer token.
     * @param now The current time in milliseconds.
     * @return The session, or null when unknown or expired.
     */

    public WebSessionRow find(String tokenHash, long now) {
        return sql.queryOne("SELECT " + COLUMNS + " FROM web_sessions WHERE token_hash = ? AND expires > ?", this::read, tokenHash, now);
    }

    /**
     * @param accountId The account.
     * @param now The current time in milliseconds.
     * @return Its live sessions, newest first.
     */

    public List<WebSessionRow> findByAccount(long accountId, long now) {
        return sql.queryAll("SELECT " + COLUMNS + " FROM web_sessions WHERE account_id = ? AND expires > ? ORDER BY issued DESC, id",
                this::read, accountId, now);
    }

    /**
     * @param accountId The account.
     * @param id A public session id.
     * @return Whether that session belongs to the account.
     */

    public boolean contains(long accountId, String id) {
        return sql.queryOne("SELECT id FROM web_sessions WHERE account_id = ? AND id = ?", row -> row.getString(1), accountId, id) != null;
    }

    /**
     * Stores a new session.
     * @param session The session.
     */

    public void insert(WebSessionRow session) {
        sql.update("INSERT INTO web_sessions (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?)",
                session.tokenHash(), session.id(), session.accountId(), session.method(), session.issued(), session.expires());
    }

    /**
     * Ends the session a token belongs to.
     * @param tokenHash The digest of its bearer token.
     */

    public void deleteByToken(String tokenHash) {
        sql.update("DELETE FROM web_sessions WHERE token_hash = ?", tokenHash);
    }

    /**
     * Ends one session of an account.
     * @param accountId The account.
     * @param id The public session id.
     */

    public void deleteById(long accountId, String id) {
        sql.update("DELETE FROM web_sessions WHERE account_id = ? AND id = ?", accountId, id);
    }

    /**
     * Ends every session of an account but one.
     * @param accountId The account.
     * @param tokenHash The digest of the token to keep.
     */

    public void deleteOthers(long accountId, String tokenHash) {
        sql.update("DELETE FROM web_sessions WHERE account_id = ? AND token_hash <> ?", accountId, tokenHash);
    }

    /**
     * Ends every session of an account.
     * @param accountId The account.
     */

    public void deleteByAccount(long accountId) {
        sql.update("DELETE FROM web_sessions WHERE account_id = ?", accountId);
    }

    /**
     * Removes the sessions that have ended.
     * @param now The current time in milliseconds.
     */

    public void deleteExpired(long now) {
        sql.update("DELETE FROM web_sessions WHERE expires <= ?", now);
    }

    /**
     * @param row A result at a session.
     * @return The session.
     * @throws SQLException When a column cannot be read.
     */

    private WebSessionRow read(ResultSet row) throws SQLException {
        return new WebSessionRow(row.getString("token_hash"), row.getString("id"), row.getLong("account_id"), row.getString("method"),
                row.getLong("issued"), row.getLong("expires"));
    }
}
