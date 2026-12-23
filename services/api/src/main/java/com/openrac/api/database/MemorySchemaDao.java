package com.openrac.api.database;

import com.openrac.common.database.Sql;

/**
 * Creates what the shared migrations expect to find in an in-memory database.
 */

final class MemorySchemaDao {
    private final Sql sql;

    /**
     * @param sql The empty database.
     */

    MemorySchemaDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * Creates the hub's own tables, as far as staff read them.
     */

    void createTables() {
        sql.update("CREATE TABLE accounts(id BIGINT PRIMARY KEY, name TEXT, password_hash TEXT, player_key TEXT, created_at TIMESTAMP, last_login TIMESTAMP)");
        sql.update("CREATE TABLE identity_log(sequence_number BIGINT PRIMARY KEY, entry TEXT)");
    }

    /**
     * Adds the rule that an account signs in with a password or a key, never both.
     */

    void addAccountCheck() {
        sql.update("ALTER TABLE accounts ADD CONSTRAINT account_auth CHECK (password_hash IS NULL OR player_key IS NULL)");
    }

    /**
     * @param table A table with one check.
     * @param name What PostgreSQL would call the check.
     */

    void renameCheck(String table, String name) {
        String current = sql.queryOne("SELECT constraint_name FROM information_schema.table_constraints WHERE table_name = ? AND constraint_type = 'CHECK'",
                row -> row.getString(1), table);
        sql.update("ALTER TABLE " + table + " RENAME CONSTRAINT \"" + current + "\" TO " + name);
    }
}
