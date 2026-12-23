package com.openrac.hub.accounts;

import com.openrac.hub.accounts.identity.NameLog;
import com.openrac.hub.home.HomeStorage;
import com.openrac.hub.accounts.identity.Profile;
import com.openrac.hub.database.Sql;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

/**
 * Accounts and sessions in PostgreSQL, in the tables the migrations create.
 */

public class PostgresAccountStore implements AccountStore {
    private static final String ACCOUNT_COLUMNS = "a.id, a.name, a.password_hash";

    private final Sql sql;

    /** @return Only pairs with both accounts already bound. */
    @Override
    public List<Friendship> friendships() {
        return sql.queryAll("""
                SELECT f.first_id, f.second_id FROM legacy_friendships f
                JOIN accounts a ON a.id = f.first_id AND a.player_key IS NOT NULL
                JOIN accounts b ON b.id = f.second_id AND b.player_key IS NOT NULL
                ORDER BY f.first_id, f.second_id
                """, row -> new Friendship(row.getLong(1), row.getLong(2)));
    }

    /** @return The social store paired with this account directory. */

    @Override
    public HomeStorage homes() {
        return new HomeStorage(sql);
    }

    /**
     * @param verified Fully replayed public log for an empty account store.
     */

    @Override
    public void restore(NameLog verified) {
        sql.transaction(tx -> {
            tx.update("LOCK TABLE accounts, identity_log IN ACCESS EXCLUSIVE MODE");

            // Never merge a public archive into an existing database.
            if (tx.queryOne("SELECT EXISTS (SELECT FROM accounts) OR EXISTS (SELECT FROM identity_log)", row -> row.getBoolean(1)))
                throw new IllegalStateException("Occupied account store.");

            long largest = verified.rebuild(profile -> {
                // Deleted and unnamed accounts retain only their public history.
                if (!profile.deleted() && profile.id() > 0)
                    tx.update("INSERT INTO accounts (id, name, player_key) OVERRIDING SYSTEM VALUE VALUES (?, ?, ?)",
                            profile.id(), profile.display(), profile.root());
            });

            for (long index = 1; index <= verified.size(); index++)
                tx.update("INSERT INTO identity_log (sequence_number, entry) VALUES (?, ?)", index, verified.entry(index));

            tx.queryOne("SELECT setval(pg_get_serial_sequence('accounts', 'id'), ?, false)", row -> row.getLong(1), largest + 1);
        });
    }

    /**
     * @return A fresh account id for the first name claim.
     */

    @Override
    public long allocate() {
        return sql.queryOne("SELECT nextval(pg_get_serial_sequence('accounts', 'id'))", row -> row.getLong(1));
    }

    /**
     * @return Names reserved for password accounts.
     */

    @Override
    public List<String> legacyNames() {
        return sql.queryAll("SELECT name FROM accounts WHERE password_hash IS NOT NULL", row -> row.getString(1));
    }

    /**
     * @return Verified on replay, in the original hub order.
     */

    @Override
    public List<String> history() {
        return sql.queryAll("SELECT entry FROM identity_log ORDER BY sequence_number", row -> row.getString(1));
    }

    /**
     * Stores a public revision and updates the owning account together.
     * @param profile The next verified revision.
     * @param sequence The log position.
     * @param entry The exact signed entry.
     */

    @Override
    public void commit(Profile profile, long sequence, String entry) {
        sql.transaction(tx -> {
            tx.update("INSERT INTO identity_log (sequence_number, entry) VALUES (?, ?)", sequence, entry);
            long id = profile.id();

            // Unnamed devices have no legacy session or stats to bind.
            if (id == 0) return;

            tx.update("DELETE FROM sessions WHERE account_id = ?", id);
            // Stats foreign keys already define account deletion.
            if (profile.deleted()) tx.update("DELETE FROM accounts WHERE id = ? AND player_key = ?", id, profile.root());
            else tx.update("""
                    INSERT INTO accounts (id, name, player_key) OVERRIDING SYSTEM VALUE VALUES (?, ?, ?)
                    ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, player_key = EXCLUDED.player_key, password_hash = NULL
                    """, id, profile.display(), profile.root());
        });
    }

    /**
     * Creates the store.
     * @param sql The runner on the database's pool.
     */

    public PostgresAccountStore(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param name An account name, in any case.
     * @return The account, or null when nobody has registered the name.
     */

    @Override
    public Account find(String name) {
        return sql.queryOne("SELECT " + ACCOUNT_COLUMNS + " FROM accounts a WHERE lower(a.name) = lower(?)", PostgresAccountStore::readAccount, name);
    }

    /**
     * Registers a name.
     * @param name The name as the player typed it.
     * @param passwordHash The password's hash.
     * @return The new account, or null when the name was taken meanwhile.
     */

    @Override
    public Account create(String name, String passwordHash) {
        String insert = "INSERT INTO accounts AS a (name, password_hash) VALUES (?, ?) ON CONFLICT DO NOTHING RETURNING " + ACCOUNT_COLUMNS;

        return sql.queryOne(insert, PostgresAccountStore::readAccount, name, passwordHash);
    }

    /**
     * Notes a successful login.
     * @param accountId The account that logged in.
     */

    @Override
    public void touch(long accountId) {
        sql.update("UPDATE accounts SET last_login = now() WHERE id = ?", accountId);
    }

    /**
     * Starts a session.
     * @param tokenHash The hash of the session's token.
     * @param accountId The account it belongs to.
     * @param expires When the token stops working.
     */

    @Override
    public void addSession(String tokenHash, long accountId, Instant expires) {
        sql.update("INSERT INTO sessions (token_hash, account_id, expires_at) VALUES (?, ?, ?)", tokenHash, accountId, Timestamp.from(expires));
    }

    /**
     * @param tokenHash The hash of a session's token.
     * @param now The time to check expiry against.
     * @return The session's account, or null when the token is unknown or expired.
     */

    @Override
    public Account findSession(String tokenHash, Instant now) {
        String query = "SELECT " + ACCOUNT_COLUMNS + " FROM sessions s JOIN accounts a ON a.id = s.account_id WHERE s.token_hash = ? AND s.expires_at > ?";

        return sql.queryOne(query, PostgresAccountStore::readAccount, tokenHash, Timestamp.from(now));
    }

    /**
     * Ends a session.
     * @param tokenHash The hash of the session's token.
     */

    @Override
    public void removeSession(String tokenHash) {
        sql.update("DELETE FROM sessions WHERE token_hash = ?", tokenHash);
    }

    /**
     * Forgets every expired session.
     * @param now The time to check expiry against.
     */

    @Override
    public void removeExpired(Instant now) {
        sql.update("DELETE FROM sessions WHERE expires_at <= ?", Timestamp.from(now));
    }

    /**
     * @param row A result at an account row.
     * @return The account.
     * @throws SQLException When a column cannot be read.
     */

    private static Account readAccount(ResultSet row) throws SQLException {
        return new Account(row.getLong("id"), row.getString("name"), row.getString("password_hash"));
    }
}
