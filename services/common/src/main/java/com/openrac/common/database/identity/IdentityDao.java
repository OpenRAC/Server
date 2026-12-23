package com.openrac.common.database.identity;

import java.util.List;

/**
 * The signed identity log as the hub stores it, committed together with the accounts it changes.
 */

public interface IdentityDao {
    /**
     * @return Every signed entry in the hub's order. The caller verifies them on replay.
     */

    List<String> findEntries();

    /**
     * Stores a signed entry and updates the account it belongs to.
     * @param identity The identity after the entry.
     * @param sequence The entry's place in the log.
     * @param entry The exact signed entry.
     * @param credential The website password hash checked for a first binding, or null.
     */

    void insert(IdentityRow identity, long sequence, String entry, String credential);

    /**
     * Fills an empty database from a verified log.
     * @param identities The final state of every identity.
     * @param entries The whole log, in order.
     * @param lastAccountId The highest account id ever given out.
     */

    void restore(List<IdentityRow> identities, List<String> entries, long lastAccountId);
}
