package com.openrac.common.database.reservations;

import com.openrac.common.database.accounts.AccountRow;
import com.openrac.common.database.accounts.MemoryAccountDao;
import com.openrac.common.database.accounts.MemoryAccountTables;
import com.openrac.common.database.accounts.StoredAccount;
import com.openrac.common.system.constants.AccountConstants;
import com.openrac.common.utils.auth.PlayerKeys;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongPredicate;

/**
 * Website reservations in memory. Here the hub keeps the website's passwords and sign-ins itself,
 * since the API has no database of its own to share.
 */

public final class MemoryReservationDao implements ReservationDao {
    private final MemoryAccountTables tables;
    private final LinkedHashMap<Long, String> credentials = new LinkedHashMap<>(); // The head is swept next.
    private final Set<Long> protectedAccounts = new HashSet<>();
    private final Map<String, HoldRow> holds = new HashMap<>();

    /**
     * Creates the Dao.
     * @param tables The accounts the reservations belong to.
     */

    public MemoryReservationDao(MemoryAccountTables tables) {
        this.tables = tables;
    }

    /**
     * @return Released names, including expired holds until their next change.
     */

    @Override
    public List<HoldRow> findHolds() {
        synchronized (tables) {
            return List.copyOf(holds.values());
        }
    }

    /**
     * @param accountId An account.
     * @return Its website password's hash, or null once a key holds the account.
     */

    @Override
    public String findCredential(long accountId) {
        synchronized (tables) {
            return credentials.get(accountId);
        }
    }

    /**
     * Reserves a name.
     * @param name The free spelling.
     * @param credential The website password's hash.
     * @return The new account, or null when the name was taken meanwhile.
     */

    @Override
    public AccountRow insert(String name, String credential) {
        synchronized (tables) {
            AccountRow account = new MemoryAccountDao(tables).insert(name, null);

            // A password registration can win the unique name.
            if (account != null) credentials.put(account.id(), credential);

            return account;
        }
    }

    /**
     * Lets a name go, for another one or for good.
     * @param hold The previous spelling and how long it stays on hold.
     * @param nextName The new spelling, empty to delete the account.
     * @param session The digest of the current website session, which the API checks itself.
     * @param credentialDigest The digest of the password hash the website checked, for a deletion.
     */

    @Override
    public void release(HoldRow hold, String nextName, String session, String credentialDigest) {
        synchronized (tables) {
            String credential = credentials.get(hold.accountId());

            // A migrated account needs a signed change instead.
            if (credential == null) throw new IllegalArgumentException("linked");

            // The API holds its local session lock during a memory deletion.
            if (nextName.isEmpty() && !PlayerKeys.hash(credential).equals(credentialDigest)) throw new IllegalArgumentException("password");

            holds.put(hold.name(), hold);

            // Deletion also retires the one-time migration credential.
            if (nextName.isEmpty()) {
                tables.remove(hold.accountId());
                forget(hold.accountId());
            } else tables.put(new AccountRow(hold.accountId(), nextName, null), null);
        }
    }

    /**
     * Releases the idle reservations on the next page, turning the queue so that a kept account
     * never blocks it.
     * @param now The time to check idleness against.
     * @param kept Accounts to leave alone, whatever their age.
     * @return The released names.
     */

    @Override
    public List<String> deleteIdle(Instant now, LongPredicate kept) {
        synchronized (tables) {
            List<String> released = new ArrayList<>();
            Instant cutoff = now.minus(AccountConstants.NAME_RESERVATION);
            int count = Math.min(AccountConstants.RESERVATION_PAGE, credentials.size());

            for (int i = 0; i < count; i++) {
                Map.Entry<Long, String> oldest = credentials.firstEntry();
                long id = oldest.getKey();
                StoredAccount account = tables.get(id);

                // Recent, protected and kept accounts go to the back.
                if (isActive(account, cutoff) || protectedAccounts.contains(id) || kept.test(id)) {
                    credentials.putLast(id, oldest.getValue());
                    continue;
                }

                tables.remove(id);
                credentials.remove(id);
                released.add(account.row().name());
            }

            return released;
        }
    }

    /**
     * @param account A reservation.
     * @param cutoff The last sign-in that still counts as idle.
     * @return Whether it was used, or registered, since then.
     */

    private static boolean isActive(StoredAccount account, Instant cutoff) {
        // An account nobody signed in to counts from its registration.
        Instant seen = account.login() == null ? account.created() : account.login();

        return seen.isAfter(cutoff);
    }

    /**
     * Notes a website sign-in.
     * @param accountId The account signing in.
     * @param credential The password hash the website checked.
     * @param now When it signed in.
     * @return Whether that is still the account's password. An account held by a key has none to check.
     */

    @Override
    public boolean signIn(long accountId, String credential, Instant now) {
        synchronized (tables) {
            String current = credentials.get(accountId);

            // The key replaced the website password.
            if (current == null) return true;

            // The password changed while the website was checking it.
            if (!current.equals(credential)) return false;

            tables.updateLogin(accountId, now);

            return true;
        }
    }

    /**
     * Replaces a website password.
     * @param accountId The account.
     * @param credential The new hash.
     * @param now When the website changed it.
     */

    @Override
    public void updateCredential(long accountId, String credential, Instant now) {
        synchronized (tables) {
            requireAccount(accountId);

            // An account held by a key has no website password.
            if (credentials.replace(accountId, credential) != null) tables.updateLogin(accountId, now);
        }
    }

    /**
     * Keeps a reservation while a staff grant or a ban on it is not published yet.
     * @param accountId The account.
     */

    @Override
    public void protect(long accountId) {
        synchronized (tables) {
            requireAccount(accountId);

            // Only reservations are ever released.
            if (credentials.containsKey(accountId)) protectedAccounts.add(accountId);
        }
    }

    /**
     * Ends protections the published policy now covers itself.
     * @param accountIds The accounts.
     */

    @Override
    public void unprotect(Set<Long> accountIds) {
        synchronized (tables) {
            protectedAccounts.removeAll(accountIds);
        }
    }

    /**
     * Forgets an account's website password, now that a key holds it or it is gone.
     * @param accountId The account.
     */

    public void forget(long accountId) {
        synchronized (tables) {
            protectedAccounts.remove(accountId);
            credentials.remove(accountId);
        }
    }

    /**
     * @param accountId The account a caller named.
     */

    private void requireAccount(long accountId) {
        // Unknown ids are refused, as a foreign key would.
        if (tables.get(accountId) == null) throw new IllegalArgumentException("missing");
    }
}
