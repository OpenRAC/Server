package com.openrac.common.database.accounts;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Login sessions in memory.
 */

public final class MemorySessionDao implements SessionDao {
    private final MemoryAccountTables tables;
    private final Map<String, Session> sessions = new HashMap<>(); // Keyed by token hash.

    /**
     * Creates the Dao.
     * @param tables The accounts the sessions belong to.
     */

    public MemorySessionDao(MemoryAccountTables tables) {
        this.tables = tables;
    }

    /**
     * Starts a session.
     * @param tokenHash The hash of the session's token.
     * @param accountId The account it belongs to.
     * @param expires When the token stops working.
     */

    @Override
    public void insert(String tokenHash, long accountId, Instant expires) {
        synchronized (tables) {
            sessions.put(tokenHash, new Session(accountId, expires));
        }
    }

    /**
     * @param tokenHash The hash of a session's token.
     * @param now The time to check expiry against.
     * @return The session's account, or null when the token is unknown or expired.
     */

    @Override
    public AccountRow findAccount(String tokenHash, Instant now) {
        synchronized (tables) {
            Session session = sessions.get(tokenHash);

            // An expired token reads as unknown until the sweep forgets it.
            if (session == null || !session.expires().isAfter(now)) return null;

            StoredAccount account = tables.get(session.accountId());

            // Its account may be gone by now.
            return account == null ? null : account.row();
        }
    }

    /**
     * Ends a session.
     * @param tokenHash The hash of the session's token.
     */

    @Override
    public void delete(String tokenHash) {
        synchronized (tables) {
            sessions.remove(tokenHash);
        }
    }

    /**
     * Forgets every expired session.
     * @param now The time to check expiry against.
     */

    @Override
    public void deleteExpired(Instant now) {
        synchronized (tables) {
            sessions.values().removeIf(session -> !session.expires().isAfter(now));
        }
    }

    /**
     * Ends every session of an account.
     * @param accountId The account, now held by a key.
     */

    public void deleteAccount(long accountId) {
        synchronized (tables) {
            sessions.values().removeIf(session -> session.accountId() == accountId);
        }
    }

    /**
     * A session as memory holds it.
     * @param accountId The account it belongs to.
     * @param expires When its token stops working.
     */

    private record Session(long accountId, Instant expires) {}
}
