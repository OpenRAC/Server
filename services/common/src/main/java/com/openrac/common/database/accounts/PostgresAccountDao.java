package com.openrac.common.database.accounts;

import com.openrac.common.database.Sql;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/**
 * Accounts in PostgreSQL.
 */

public final class PostgresAccountDao implements AccountDao {
    private final Sql sql;

    /**
     * Creates the Dao.
     * @param sql The runner on the pool, or inside a transaction.
     */

    public PostgresAccountDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @return A fresh account id for the first name claim.
     */

    @Override
    public long allocateId() {
        return sql.queryOne("SELECT nextval(pg_get_serial_sequence('accounts', 'id'))", row -> row.getLong(1));
    }

    /**
     * @param name An account name, in any case.
     * @return The account, or null when nobody has registered the name.
     */

    @Override
    public AccountRow find(String name) {
        return sql.queryOne("SELECT id, name, password_hash FROM accounts WHERE lower(name) = lower(?)", PostgresAccountDao::readRow, name);
    }

    /**
     * @return Names registered without a key: password accounts and website reservations.
     */

    @Override
    public List<String> findUnboundNames() {
        return sql.queryAll("SELECT name FROM accounts WHERE player_key IS NULL", row -> row.getString(1));
    }

    /**
     * Registers a password account.
     * @param name The name as the player typed it.
     * @param passwordHash The password's hash.
     * @return The new account, or null when the name was taken meanwhile.
     */

    @Override
    public AccountRow insert(String name, String passwordHash) {
        return sql.queryOne("INSERT INTO accounts (name, password_hash) VALUES (?, ?) ON CONFLICT DO NOTHING RETURNING id, name, password_hash",
                PostgresAccountDao::readRow, name, passwordHash);
    }

    /**
     * Notes a successful login.
     * @param accountId The account that logged in.
     */

    @Override
    public void updateLogin(long accountId) {
        sql.update("UPDATE accounts SET last_login = now() WHERE id = ?", accountId);
    }

    /**
     * @param row A result with an account's id, name and password_hash.
     * @return The account.
     * @throws SQLException When a column cannot be read.
     */

    static AccountRow readRow(ResultSet row) throws SQLException {
        return new AccountRow(row.getLong("id"), row.getString("name"), row.getString("password_hash"));
    }
}
