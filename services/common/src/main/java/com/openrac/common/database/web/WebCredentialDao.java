package com.openrac.common.database.web;

import com.openrac.common.database.Sql;

/**
 * Reads and replaces website password hashes.
 */

public final class WebCredentialDao {
    private final Sql sql;

    /**
     * @param sql The runner on the pool or inside a transaction.
     */

    public WebCredentialDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * Finds an account by its name, with or without a website password.
     * @param name The account name, in any case.
     * @return The account's credential, or null when the name is unknown.
     */

    public WebCredentialRow findByName(String name) {
        return sql.queryOne("""
                SELECT a.id, c.password_hash FROM accounts a LEFT JOIN web_credentials c ON c.account_id = a.id
                WHERE lower(a.name) = lower(?)
                """, row -> new WebCredentialRow(row.getLong(1), row.getString(2)), name);
    }

    /**
     * @param accountId The account.
     * @return Its password hash, or null when it never set a password.
     */

    public String findHash(long accountId) {
        return sql.queryOne("SELECT password_hash FROM web_credentials WHERE account_id = ?", row -> row.getString(1), accountId);
    }

    /**
     * Stores a new account's password.
     * @param accountId The account.
     * @param passwordHash Its bcrypt hash.
     */

    public void insert(long accountId, String passwordHash) {
        sql.update("INSERT INTO web_credentials (account_id, password_hash) VALUES (?, ?)", accountId, passwordHash);
    }

    /**
     * Sets a password, whether or not the account had one.
     * @param accountId The account.
     * @param passwordHash The new bcrypt hash.
     */

    public void replace(long accountId, String passwordHash) {
        sql.update("DELETE FROM web_credentials WHERE account_id = ?", accountId);
        insert(accountId, passwordHash);
    }
}
