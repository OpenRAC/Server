package com.openrac.common.database.accounts;

import java.util.List;

/**
 * Players' accounts: a number that never changes, and the name shown for it. Every call may block, so
 * callers stay off the event loops.
 */

public interface AccountDao {
    /**
     * @return A fresh account id for the first name claim.
     */

    long allocateId();

    /**
     * @param name An account name, in any case.
     * @return The account, or null when nobody has registered the name.
     */

    AccountRow find(String name);

    /**
     * @return Names registered without a key: password accounts and website reservations.
     */

    List<String> findUnboundNames();

    /**
     * Registers a password account.
     * @param name The name as the player typed it.
     * @param passwordHash The password's hash.
     * @return The new account, or null when the name was taken meanwhile.
     */

    AccountRow insert(String name, String passwordHash);

    /**
     * Notes a successful login.
     * @param accountId The account that logged in.
     */

    void updateLogin(long accountId);
}
