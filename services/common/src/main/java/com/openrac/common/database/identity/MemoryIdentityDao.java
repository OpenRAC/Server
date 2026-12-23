package com.openrac.common.database.identity;

import com.openrac.common.database.accounts.AccountRow;
import com.openrac.common.database.accounts.MemoryAccountTables;
import com.openrac.common.database.accounts.MemorySessionDao;
import com.openrac.common.database.reservations.MemoryReservationDao;

import java.util.ArrayList;
import java.util.List;

/**
 * The identity log in memory.
 */

public final class MemoryIdentityDao implements IdentityDao {
    private final MemoryAccountTables tables;
    private final MemorySessionDao sessions;
    private final MemoryReservationDao reservations;
    private final List<String> entries = new ArrayList<>();

    /**
     * Creates the Dao.
     * @param tables The accounts the identities hold.
     * @param sessions The password sessions a key ends.
     * @param reservations The website passwords a key replaces.
     */

    public MemoryIdentityDao(MemoryAccountTables tables, MemorySessionDao sessions, MemoryReservationDao reservations) {
        this.tables = tables;
        this.sessions = sessions;
        this.reservations = reservations;
    }

    /**
     * @return Every signed entry in the hub's order.
     */

    @Override
    public List<String> findEntries() {
        synchronized (tables) {
            return List.copyOf(entries);
        }
    }

    /**
     * Stores a signed entry and updates the account it belongs to.
     * @param identity The identity after the entry.
     * @param sequence The entry's place in the log.
     * @param entry The exact signed entry.
     * @param credential The website password hash checked for a first binding, or null.
     */

    @Override
    public void insert(IdentityRow identity, long sequence, String entry, String credential) {
        synchronized (tables) {
            long id = identity.accountId();

            reservations.forget(id);

            // A key ends every outstanding password session.
            if (tables.get(id) != null) sessions.deleteAccount(id);

            // An unnamed first device has no ladder row yet.
            if (identity.hasAccount()) tables.put(new AccountRow(id, identity.name(), null), identity.playerKey());
            else tables.remove(id);

            entries.add(entry);
        }
    }

    /**
     * Fills an empty hub from a verified log.
     * @param identities The final state of every identity.
     * @param entries The whole log, in order.
     * @param lastAccountId The highest account id ever given out.
     */

    @Override
    public void restore(List<IdentityRow> identities, List<String> entries, long lastAccountId) {
        synchronized (tables) {
            // Never merge a public archive into a password database.
            if (!this.entries.isEmpty() || !tables.isEmpty()) throw new IllegalStateException("Occupied account store.");

            tables.setNextId(lastAccountId + 1);

            for (IdentityRow identity : identities) {
                // Only named accounts received numeric ids.
                if (identity.hasAccount()) tables.put(new AccountRow(identity.accountId(), identity.name(), null), identity.playerKey());
            }

            this.entries.addAll(entries);
        }
    }
}
