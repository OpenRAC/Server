package com.openrac.common.database.accounts;

import java.time.Instant;
import java.util.List;

/**
 * Accounts in memory.
 */

public final class MemoryAccountDao implements AccountDao {
    private final MemoryAccountTables tables;

    /**
     * Creates the Dao.
     * @param tables The tables it shares with the other memory Daos.
     */

    public MemoryAccountDao(MemoryAccountTables tables) {
        this.tables = tables;
    }

    /**
     * @return A fresh account id for the first name claim.
     */

    @Override
    public long allocateId() {
        synchronized (tables) {
            return tables.allocateId();
        }
    }

    /**
     * @param name An account name, in any case.
     * @return The account, or null when nobody has registered the name.
     */

    @Override
    public AccountRow find(String name) {
        synchronized (tables) {
            return tables.find(name);
        }
    }

    /**
     * @return Names registered without a key: password accounts and website reservations.
     */

    @Override
    public List<String> findUnboundNames() {
        return findAll().stream().filter(account -> account.playerKey() == null).map(account -> account.row().name()).toList();
    }

    /**
     * Registers a password account.
     * @param name The name as the player typed it.
     * @param passwordHash The password's hash.
     * @return The new account, or null when the name was taken meanwhile.
     */

    @Override
    public AccountRow insert(String name, String passwordHash) {
        synchronized (tables) {
            // Names are unique in any case, as in the database.
            if (tables.find(name) != null) return null;

            AccountRow account = new AccountRow(tables.allocateId(), name, passwordHash);

            tables.put(account, null);

            return account;
        }
    }

    /**
     * Notes a successful login.
     * @param accountId The account that logged in.
     */

    @Override
    public void updateLogin(long accountId) {
        synchronized (tables) {
            tables.updateLogin(accountId, Instant.now());
        }
    }

    /**
     * @return Every account, for the operators of a hub without a database.
     */

    public List<StoredAccount> findAll() {
        synchronized (tables) {
            return tables.getAll();
        }
    }
}
