package com.openrac.hub.directory;

import com.openrac.common.database.accounts.AccountDao;
import com.openrac.common.database.reservations.HoldRow;
import com.openrac.hub.database.HubStorage;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Names no key has claimed yet: password accounts, website reservations and what the website let go.
 * It only answers under the directory's lock.
 */

public final class NameReservations {
    private final AccountDao accounts;
    private final NameLog log;

    private final Map<String, Integer> unbound = new HashMap<>(); // Accounts without a key, by skeleton.
    private final Map<String, HoldRow> holds = new HashMap<>(); // Released website names, by skeleton.

    /**
     * Loads every reservation.
     * @param storage The hub's accounts.
     * @param log The names that do have a key.
     */

    NameReservations(HubStorage storage, NameLog log) {
        this.accounts = storage.getAccounts();
        this.log = log;

        for (String name : accounts.findUnboundNames()) reserve(name);
        for (HoldRow hold : storage.getReservations().findHolds()) holds.put(Names.getSkeleton(hold.name()), hold);
    }

    /**
     * @param name The name of an account without a key, possibly older than skeleton checks.
     */

    public void reserve(String name) {
        unbound.merge(Names.getSkeleton(name), 1, Integer::sum);
    }

    /**
     * Releases one spelling without losing a separate confusable reservation.
     * @param name The spelling.
     */

    public void release(String name) {
        unbound.computeIfPresent(Names.getSkeleton(name), (skeleton, count) -> count == 1 ? null : count - 1);
    }

    /**
     * Keeps a released website name for its last owner.
     * @param hold The spelling and its grace period.
     */

    public void hold(HoldRow hold) {
        holds.put(Names.getSkeleton(hold.name()), hold);
    }

    /**
     * @param account A website account.
     * @param now Epoch second.
     * @return The names it let go and may still take back.
     */

    public List<HoldRow> findHolds(long account, long now) {
        return holds.values().stream().filter(hold -> hold.accountId() == account && hold.until() > now).toList();
    }

    /**
     * @param name Proposed name.
     * @param root Player public key, or empty.
     * @param now Epoch second.
     * @return Availability, including accounts without a key.
     */

    public NameStatus getStatus(String name, String root, long now) {
        // Lists show these to tell accounts without a name apart.
        if (Names.isUnnamedLabel(name)) return NameStatus.INVALID;

        // Password accounts stay reserved until the one-time migration.
        if (unbound.containsKey(Names.getSkeleton(name))) return accounts.find(name) == null ? NameStatus.CLOSE : NameStatus.TAKEN;

        HoldRow hold = holds.get(Names.getSkeleton(name));

        // A released display still reserves its entire confusable family.
        if (hold != null && hold.until() > now) return NameStatus.compare(name, hold.name());

        return log.getStatus(name, root, now);
    }

    /**
     * @return Whether every known name belongs to a key.
     */

    public boolean isEmpty() {
        return unbound.isEmpty();
    }
}
