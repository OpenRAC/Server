package com.openrac.hub.accounts;

import com.openrac.hub.accounts.identity.NameLog;
import com.openrac.hub.home.HomeStorage;
import com.openrac.hub.accounts.identity.Profile;
import com.openrac.hub.database.Sql;
import com.openrac.identity.PlayerKeys;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongPredicate;

/**
 * Accounts and sessions in PostgreSQL, in the tables the migrations create.
 */

public class PostgresAccountStore implements AccountStore {
    private static final String ACCOUNT_COLUMNS = "a.id, a.name, a.password_hash";

    private final Sql sql;
    private long after;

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
        return sql.queryAll("SELECT name FROM accounts WHERE player_key IS NULL", row -> row.getString(1));
    }

    /** @return Retained website spellings after a restart. */

    @Override
    public List<Hold> holds() {
        return sql.queryAll("SELECT name, account_id, until_seconds FROM web_holds", row -> new Hold(row.getString(1), row.getLong(2), row.getLong(3)));
    }

    /** @param name Reserved spelling. @param hash Website hash. @return The unbound account. */

    @Override
    public Account register(String name, String hash) {
        long id = allocate();
        sql.transaction(tx -> {
            tx.update("INSERT INTO accounts (id, name) OVERRIDING SYSTEM VALUE VALUES (?, ?)", id, name);
            tx.update("INSERT INTO web_credentials VALUES (?, ?)", id, hash);
        });
        return new Account(id, name, null);
    }

    /** Skip a busy staff transaction to avoid blocking a concurrent directory request. */

    @Override
    public List<String> expireReservations(Instant now, LongPredicate bound) {
        List<String> released = new ArrayList<>();
        sql.transaction(tx -> {
            if (tx.queryOne("SELECT id FROM admin_settings WHERE id = 1 FOR UPDATE SKIP LOCKED", row -> row.getInt(1)) == null) return;

            // Advance past recent and protected rows too.
            List<Long> page = tx.queryAll("""
                    SELECT id FROM accounts WHERE id > ? AND player_key IS NULL AND password_hash IS NULL
                    ORDER BY id LIMIT ? FOR UPDATE SKIP LOCKED
                    """, row -> row.getLong(1), after, RESERVATION_BATCH);
            Timestamp cutoff = Timestamp.from(now.minus(RESERVATION));
            for (long id : page) {
                // Clan membership and signed results both require a key.
                if (bound.test(id)) continue;

                String name = tx.queryOne("""
                        DELETE FROM accounts a WHERE a.id = ? AND a.player_key IS NULL AND a.password_hash IS NULL
                        AND COALESCE(a.last_login, a.created_at) <= ?
                        AND EXISTS (SELECT 1 FROM web_credentials WHERE account_id = a.id)
                        AND NOT EXISTS (SELECT 1 FROM admin_roles WHERE account_id = a.id)
                        AND NOT EXISTS (SELECT 1 FROM server_roles WHERE account_id = a.id)
                        AND NOT EXISTS (SELECT 1 FROM bans WHERE target = 'ACCOUNT' AND subject = CAST(a.id AS VARCHAR))
                        AND NOT EXISTS (SELECT 1 FROM sanction_accounts WHERE account_id = a.id)
                        AND NOT EXISTS (SELECT 1 FROM game_players WHERE account_id = a.id)
                        AND NOT EXISTS (SELECT 1 FROM player_stats WHERE account_id = a.id)
                        AND NOT EXISTS (SELECT 1 FROM ladder_stats WHERE account_id = a.id)
                        AND NOT EXISTS (SELECT 1 FROM career_stats WHERE account_id = a.id)
                        AND NOT EXISTS (SELECT 1 FROM verified_rankings WHERE account_id = a.id)
                        RETURNING a.name
                        """, row -> row.getString(1), id, cutoff);
                if (name != null) released.add(name);
            }
            after = page.size() == RESERVATION_BATCH ? page.getLast() : 0;
        });
        return released;
    }

    /** @param id Account being bound. @return Its website hash before the first migration. */

    @Override
    public String binding(long id) {
        return sql.queryOne("""
                SELECT w.password_hash FROM web_credentials w JOIN accounts a ON a.id = w.account_id
                WHERE a.id = ? AND a.player_key IS NULL AND a.password_hash IS NULL
                """, row -> row.getString(1), id);
    }

    /** @param hold Previous spelling. @param next New spelling, empty for deletion.
     * @param session Digest of the current session. @param verifier Digest of the checked hash for deletion.
     */

    @Override
    public void release(Hold hold, String next, String session, String verifier) {
        sql.transaction(tx -> {
            // Never wait for an operator who may be calling this directory.
            if (tx.queryOne("SELECT id FROM admin_settings WHERE id = 1 FOR UPDATE SKIP LOCKED", row -> row.getInt(1)) == null)
                throw new IllegalArgumentException("busy");

            String stored = tx.queryOne("""
                    SELECT w.password_hash FROM accounts a JOIN web_credentials w ON w.account_id = a.id
                    JOIN web_sessions s ON s.account_id = a.id
                    WHERE a.id = ? AND a.name = ? AND a.player_key IS NULL AND a.password_hash IS NULL
                    AND s.token_hash = ? AND s.expires > ? FOR UPDATE
                    """, row -> row.getString(1), hold.account(), hold.name(), session, System.currentTimeMillis());
            if (stored == null || next.isEmpty() && !PlayerKeys.hash(stored).equals(verifier)) throw new IllegalArgumentException("password");

            if (next.isEmpty() && tx.queryOne("""
                    SELECT r.account_id FROM admin_roles r LEFT JOIN staff_policy p ON p.account_id = r.account_id
                    WHERE r.account_id = ? AND (p.expires IS NULL OR p.expires = 0 OR p.expires > ?)
                    """, row -> row.getLong(1), hold.account(), System.currentTimeMillis()) != null) throw new IllegalArgumentException("owner");

            tx.update("DELETE FROM web_holds WHERE name = ? OR until_seconds <= ?", hold.name(), Instant.now().getEpochSecond());
            tx.update("INSERT INTO web_holds VALUES (?, ?, ?)", hold.name(), hold.account(), hold.until());
            // Deleting the account cascades to credentials and sessions.
            if (next.isEmpty()) tx.update("DELETE FROM accounts WHERE id = ? AND player_key IS NULL", hold.account());
            else tx.update("UPDATE accounts SET name = ? WHERE id = ? AND player_key IS NULL", next, hold.account());
        });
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
        bind(profile, sequence, entry, null);
    }

    /** Recheck a concurrently replaceable website verifier before committing the key. */

    @Override
    public void bind(Profile profile, long sequence, String entry, String verifier) {
        sql.transaction(tx -> {
            // The API can rotate a website password while the hub verifies it.
            if (verifier != null && !verifier.equals(tx.queryOne("SELECT password_hash FROM web_credentials WHERE account_id = ? FOR UPDATE",
                    row -> row.getString(1), profile.id()))) throw new IllegalArgumentException("password");

            // A signed deletion must preserve the last owner too.
            if (profile.deleted()) {
                tx.queryOne("SELECT id FROM accounts WHERE id = ? FOR UPDATE", row -> row.getLong(1), profile.id());
                if (tx.queryOne("""
                        SELECT r.account_id FROM admin_roles r LEFT JOIN staff_policy p ON p.account_id = r.account_id
                        WHERE r.account_id = ? AND (p.expires IS NULL OR p.expires = 0 OR p.expires > ?)
                        """, row -> row.getLong(1), profile.id(), System.currentTimeMillis()) != null) throw new IllegalArgumentException("owner");
            }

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
