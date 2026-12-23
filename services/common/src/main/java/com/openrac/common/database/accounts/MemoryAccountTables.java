package com.openrac.common.database.accounts;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The account tables of a hub without a database: a LAN party or a private box. Everything is gone
 * when the hub stops. The memory Daos share one instance and lock on it, so a change across several
 * tables is as whole as a transaction.
 */

public final class MemoryAccountTables {
    private final Map<Long, StoredAccount> accounts = new HashMap<>();
    private final Map<String, Long> names = new HashMap<>(); // Keyed by the lower-case name.
    private long nextId = 1;

    /**
     * @return A fresh account id.
     */

    public long allocateId() {
        return nextId++;
    }

    /**
     * Adds or replaces an account. A new name frees the old one.
     * @param row The account.
     * @param playerKey The key that holds it, or null.
     */

    public void put(AccountRow row, String playerKey) {
        StoredAccount old = accounts.get(row.id());
        // A renamed account keeps its history.
        Instant created = old == null ? Instant.now() : old.created();
        Instant login = old == null ? null : old.login();

        // Its old spelling belongs to nobody now.
        if (old != null) names.remove(fold(old.row().name()));

        names.put(fold(row.name()), row.id());
        accounts.put(row.id(), new StoredAccount(row, playerKey, created, login));
    }

    /**
     * @param accountId The account to forget, if it exists.
     */

    public void remove(long accountId) {
        StoredAccount old = accounts.remove(accountId);

        // An unnamed device never had a row.
        if (old != null) names.remove(fold(old.row().name()));
    }

    /**
     * @param accountId The account that logged in.
     * @param now When it did.
     */

    public void updateLogin(long accountId, Instant now) {
        accounts.computeIfPresent(accountId, (id, account) -> new StoredAccount(account.row(), account.playerKey(), account.created(), now));
    }

    /**
     * @param name An account name, in any case.
     * @return The account, or null when nobody has registered the name.
     */

    public AccountRow find(String name) {
        Long id = names.get(fold(name));

        return id == null ? null : accounts.get(id).row();
    }

    /**
     * @param accountId An account.
     * @return What memory holds of it, or null.
     */

    public StoredAccount get(long accountId) {
        return accounts.get(accountId);
    }

    /**
     * @return Every account.
     */

    public List<StoredAccount> getAll() {
        return List.copyOf(accounts.values());
    }

    /**
     * @return Whether no account exists yet.
     */

    public boolean isEmpty() {
        return accounts.isEmpty();
    }

    /**
     * @param nextId The next id to hand out, after an import.
     */

    public void setNextId(long nextId) {
        this.nextId = nextId;
    }

    /**
     * @param name An account name.
     * @return The name as the unique index compares it.
     */

    private static String fold(String name) {
        return name.toLowerCase(Locale.ROOT);
    }
}
