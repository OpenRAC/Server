package com.openrac.common.database.reservations;

import com.openrac.common.database.Sql;
import com.openrac.common.database.accounts.AccountGuardDao;
import com.openrac.common.database.accounts.AccountRow;
import com.openrac.common.database.accounts.PostgresAccountDao;
import com.openrac.common.system.constants.AccountConstants;
import com.openrac.common.utils.auth.PlayerKeys;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.LongPredicate;

/**
 * Website reservations in PostgreSQL. The API writes sign-ins, new passwords, staff grants and bans
 * to the same database, so those calls have nothing left to do here.
 */

public final class PostgresReservationDao implements ReservationDao {
    private final Sql sql;
    private long lastId; // Where the next page of idle accounts starts.

    /**
     * Creates the Dao. One instance keeps its place in the queue of idle accounts.
     * @param sql The runner on the pool.
     */

    public PostgresReservationDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @return Released names that may still be on hold, also after a restart.
     */

    @Override
    public List<HoldRow> findHolds() {
        return sql.queryAll("SELECT name, account_id, until_seconds FROM web_holds", row -> new HoldRow(row.getString(1), row.getLong(2), row.getLong(3)));
    }

    /**
     * @param accountId An account.
     * @return Its website password's hash, or null once a key holds the account.
     */

    @Override
    public String findCredential(long accountId) {
        return sql.queryOne("""
                SELECT w.password_hash FROM web_credentials w JOIN accounts a ON a.id = w.account_id
                WHERE a.id = ? AND a.player_key IS NULL AND a.password_hash IS NULL
                """, row -> row.getString(1), accountId);
    }

    /**
     * Reserves a name.
     * @param name The free spelling.
     * @param credential The website password's hash.
     * @return The new account.
     */

    @Override
    public AccountRow insert(String name, String credential) {
        long id = new PostgresAccountDao(sql).allocateId();

        sql.transaction(transaction -> {
            transaction.update("INSERT INTO accounts (id, name) OVERRIDING SYSTEM VALUE VALUES (?, ?)", id, name);
            transaction.update("INSERT INTO web_credentials VALUES (?, ?)", id, credential);
        });

        return new AccountRow(id, name, null);
    }

    /**
     * Lets a name go, for another one or for good.
     * @param hold The previous spelling and how long it stays on hold.
     * @param nextName The new spelling, empty to delete the account.
     * @param session The digest of the current website session.
     * @param credentialDigest The digest of the password hash the website checked, for a deletion.
     */

    @Override
    public void release(HoldRow hold, String nextName, String session, String credentialDigest) {
        sql.transaction(transaction -> {
            AccountGuardDao guard = new AccountGuardDao(transaction);

            // Never wait for an operator who may be calling this directory.
            if (!guard.lockStaffSettings()) throw new IllegalArgumentException("busy");

            String credential = lockCredential(transaction, hold, session);

            // The session must still own the name, and a deletion its password.
            if (credential == null || nextName.isEmpty() && !PlayerKeys.hash(credential).equals(credentialDigest))
                throw new IllegalArgumentException("password");

            // Staff step down before they delete their account.
            if (nextName.isEmpty() && guard.hasActiveRole(hold.accountId())) throw new IllegalArgumentException("owner");

            transaction.update("DELETE FROM web_holds WHERE name = ? OR until_seconds <= ?", hold.name(), Instant.now().getEpochSecond());
            transaction.update("INSERT INTO web_holds VALUES (?, ?, ?)", hold.name(), hold.accountId(), hold.until());

            // Deleting the account cascades to credentials and sessions.
            if (nextName.isEmpty()) transaction.update("DELETE FROM accounts WHERE id = ? AND player_key IS NULL", hold.accountId());
            else transaction.update("UPDATE accounts SET name = ? WHERE id = ? AND player_key IS NULL", nextName, hold.accountId());
        });
    }

    /**
     * @param transaction The release's transaction.
     * @param hold The name being let go.
     * @param session The digest of the current website session.
     * @return The account's password hash, locked, or null when the session no longer owns the name.
     */

    private static String lockCredential(Sql transaction, HoldRow hold, String session) {
        return transaction.queryOne("""
                SELECT w.password_hash FROM accounts a JOIN web_credentials w ON w.account_id = a.id
                JOIN web_sessions s ON s.account_id = a.id
                WHERE a.id = ? AND a.name = ? AND a.player_key IS NULL AND a.password_hash IS NULL
                AND s.token_hash = ? AND s.expires > ? FOR UPDATE
                """, row -> row.getString(1), hold.accountId(), hold.name(), session, System.currentTimeMillis());
    }

    /**
     * Releases the idle reservations on the next page. A busy staff transaction skips this round
     * instead of blocking a concurrent directory request.
     * @param now The time to check idleness against.
     * @param kept Accounts to leave alone, whatever their age.
     * @return The released names.
     */

    @Override
    public List<String> deleteIdle(Instant now, LongPredicate kept) {
        return sql.compute(transaction -> {
            List<String> released = new ArrayList<>();

            // The next sweep tries this page again.
            if (!new AccountGuardDao(transaction).lockStaffSettings()) return released;

            // Advance past recent and protected rows too.
            List<Long> page = transaction.queryAll("""
                    SELECT id FROM accounts WHERE id > ? AND player_key IS NULL AND password_hash IS NULL
                    ORDER BY id LIMIT ? FOR UPDATE SKIP LOCKED
                    """, row -> row.getLong(1), lastId, AccountConstants.RESERVATION_PAGE);
            Timestamp cutoff = Timestamp.from(now.minus(AccountConstants.NAME_RESERVATION));

            for (long id : page) {
                // Clan membership and signed results both require a key.
                String name = kept.test(id) ? null : deleteUnused(transaction, id, cutoff);

                // Accounts still in use stay.
                if (name != null) released.add(name);
            }

            // A short page was the last one.
            lastId = page.size() == AccountConstants.RESERVATION_PAGE ? page.getLast() : 0;

            return released;
        });
    }

    /**
     * Deletes a reservation nothing refers to.
     * @param transaction The sweep's transaction.
     * @param accountId The account.
     * @param cutoff The last sign-in that still counts as idle.
     * @return Its name, or null when it stays.
     */

    private static String deleteUnused(Sql transaction, long accountId, Timestamp cutoff) {
        return transaction.queryOne("""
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
                """, row -> row.getString(1), accountId, cutoff);
    }

    /**
     * The API checked the password against this same table.
     * @param accountId The account signing in.
     * @param credential The password hash the website checked.
     * @param now When it signed in.
     * @return Always true.
     */

    @Override
    public boolean signIn(long accountId, String credential, Instant now) {
        return true;
    }

    /**
     * The API already wrote it.
     * @param accountId The account.
     * @param credential The new hash.
     * @param now When the website changed it.
     */

    @Override
    public void updateCredential(long accountId, String credential, Instant now) {}

    /**
     * The sweep reads the grants and bans themselves.
     * @param accountId The account.
     */

    @Override
    public void protect(long accountId) {}

    /**
     * Nothing was protected.
     * @param accountIds The accounts.
     */

    @Override
    public void unprotect(Set<Long> accountIds) {}
}
