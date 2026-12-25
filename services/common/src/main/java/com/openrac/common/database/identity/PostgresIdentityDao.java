package com.openrac.common.database.identity;

import com.openrac.common.database.Sql;
import com.openrac.common.database.accounts.AccountGuardDao;

import java.util.List;

/**
 * The identity log in PostgreSQL.
 */

public final class PostgresIdentityDao implements IdentityDao {
    private final Sql sql;

    /**
     * Creates the Dao.
     * @param sql The runner on the pool.
     */

    public PostgresIdentityDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @return Every signed entry in the hub's order.
     */

    @Override
    public List<String> findEntries() {
        return sql.queryAll("SELECT entry FROM identity_log ORDER BY sequence_number", row -> row.getString(1));
    }

    /**
     * Stores a signed entry and updates the account it belongs to, in one transaction.
     * @param identity The identity after the entry.
     * @param sequence The entry's place in the log.
     * @param entry The exact signed entry.
     * @param credential The website password hash checked for a first binding, or null.
     */

    @Override
    public void insert(IdentityRow identity, long sequence, String entry, String credential) {
        sql.transaction(transaction -> {
            // The API can change a website password while the hub verifies it.
            if (credential != null && !credential.equals(lockCredential(transaction, identity.accountId())))
                throw new IllegalArgumentException("password");

            // A signed deletion must keep the last owner too.
            if (identity.deleted()) requireNoRole(transaction, identity.accountId());

            insertEntry(transaction, sequence, entry);
            new IdentitySessions(transaction).follow(entry);

            // Unnamed devices have no session or stats to bind.
            if (identity.accountId() != 0) bindAccount(transaction, identity);
        });
    }

    /**
     * @param transaction The entry's transaction.
     * @param accountId The account being bound.
     * @return Its website password's hash, locked.
     */

    private static String lockCredential(Sql transaction, long accountId) {
        return transaction.queryOne("SELECT password_hash FROM web_credentials WHERE account_id = ? FOR UPDATE", row -> row.getString(1), accountId);
    }

    /**
     * @param transaction The entry's transaction.
     * @param accountId The account being deleted, which must hold no staff role.
     */

    private static void requireNoRole(Sql transaction, long accountId) {
        AccountGuardDao guard = new AccountGuardDao(transaction);

        guard.lockAccount(accountId);

        // Staff step down before they delete their account.
        if (guard.hasActiveRole(accountId)) throw new IllegalArgumentException("owner");
    }

    /**
     * @param transaction The entry's transaction.
     * @param identity A named identity, whose key now holds the account.
     */

    private static void bindAccount(Sql transaction, IdentityRow identity) {
        transaction.update("DELETE FROM sessions WHERE account_id = ?", identity.accountId());

        // Stats foreign keys already define account deletion.
        if (identity.deleted())
            transaction.update("DELETE FROM accounts WHERE id = ? AND player_key = ?", identity.accountId(), identity.playerKey());
        else transaction.update("""
                INSERT INTO accounts (id, name, player_key) OVERRIDING SYSTEM VALUE VALUES (?, ?, ?)
                ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, player_key = EXCLUDED.player_key, password_hash = NULL
                """, identity.accountId(), identity.name(), identity.playerKey());
    }

    /**
     * Fills an empty database from a verified log.
     * @param identities The final state of every identity.
     * @param entries The whole log, in order.
     * @param lastAccountId The highest account id ever given out.
     */

    @Override
    public void restore(List<IdentityRow> identities, List<String> entries, long lastAccountId) {
        sql.transaction(transaction -> {
            transaction.update("LOCK TABLE accounts, identity_log IN ACCESS EXCLUSIVE MODE");

            // Never merge a public archive into an existing database.
            if (transaction.exists("SELECT 1 FROM accounts LIMIT 1") || transaction.exists("SELECT 1 FROM identity_log LIMIT 1"))
                throw new IllegalStateException("Occupied account store.");

            for (IdentityRow identity : identities) {
                // Deleted and unnamed identities keep only their public history.
                if (identity.hasAccount())
                    transaction.update("INSERT INTO accounts (id, name, player_key) OVERRIDING SYSTEM VALUE VALUES (?, ?, ?)",
                            identity.accountId(), identity.name(), identity.playerKey());
            }

            for (int i = 0; i < entries.size(); i++) insertEntry(transaction, i + 1, entries.get(i));

            transaction.queryOne("SELECT setval(pg_get_serial_sequence('accounts', 'id'), ?, false)", row -> row.getLong(1), lastAccountId + 1);
        });
    }

    /**
     * @param transaction The entry's transaction.
     * @param sequence The entry's place in the log, from 1.
     * @param entry The exact signed entry.
     */

    private static void insertEntry(Sql transaction, long sequence, String entry) {
        transaction.update("INSERT INTO identity_log (sequence_number, entry) VALUES (?, ?)", sequence, entry);
    }
}
