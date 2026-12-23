package com.openrac.common.database.players;

import com.openrac.common.database.Sql;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;

/**
 * The accounts table as staff see it. No statement here reads a password.
 */

public final class PlayerDao {
    private static final String COLUMNS = "SELECT id, name, player_key, created_at, last_login FROM accounts ";

    private final Sql sql;

    /**
     * @param sql The transaction, or the pool.
     */

    public PlayerDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param account An account.
     * @return Whether it exists.
     */

    public boolean exists(long account) {
        return sql.exists("SELECT id FROM accounts WHERE id = ?", account);
    }

    /**
     * @param account An account.
     * @return Its public fields, or null.
     */

    public PlayerRow find(long account) {
        return sql.queryOne(COLUMNS + "WHERE id = ?", PlayerDao::read, account);
    }

    /**
     * @return Every account, by number.
     */

    public List<PlayerRow> findAll() {
        return sql.queryAll(COLUMNS + "ORDER BY id", PlayerDao::read);
    }

    /**
     * Only PostgreSQL has the functions this needs. A caller without it filters {@link #findAll()}.
     * @param term Part of a name, a whole number, or how a key or its fingerprint starts, in lower case.
     * @param limit The most rows.
     * @param offset How many rows to skip.
     * @return The accounts that match, by number.
     */

    public List<PlayerRow> search(String term, int limit, int offset) {
        return sql.queryAll(COLUMNS + """
                WHERE position(? IN lower(name)) > 0 OR CAST(id AS VARCHAR) = ? OR position(? IN player_key) = 1
                OR position(? IN encode(sha256(convert_to(player_key, 'UTF8')), 'hex')) = 1 ORDER BY id LIMIT ? OFFSET ?
                """, PlayerDao::read, term, term, term, term, limit, offset);
    }

    /**
     * @param name A name, in any case.
     * @return Its account, or null.
     */

    public Long findId(String name) {
        return sql.queryOne("SELECT id FROM accounts WHERE lower(name) = lower(?)", row -> row.getLong(1), name);
    }

    /**
     * @param playerKey A public key.
     * @return Its account, or null.
     */

    public Long findIdByKey(String playerKey) {
        return sql.queryOne("SELECT id FROM accounts WHERE player_key = ?", row -> row.getLong(1), playerKey);
    }

    /**
     * @param account An account.
     * @return Whether only the website knows it: it has no key and no game password.
     */

    public boolean isReservation(long account) {
        return sql.exists("""
                SELECT a.id FROM accounts a JOIN web_credentials w ON a.id = w.account_id
                WHERE a.id = ? AND a.player_key IS NULL AND a.password_hash IS NULL
                """, account);
    }

    /**
     * @param row The result, at the row.
     * @return The account.
     */

    private static PlayerRow read(ResultSet row) throws SQLException {
        Timestamp login = row.getTimestamp(5);
        // An account can be registered and never used.
        return new PlayerRow(row.getLong(1), row.getString(2), row.getString(3), row.getTimestamp(4).toInstant(), login == null ? null : login.toInstant());
    }
}
