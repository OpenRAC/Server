package com.openrac.common.database.reservations;

import com.openrac.common.database.accounts.AccountRow;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.function.LongPredicate;

/**
 * Names reserved on the website before any key holds them, with the website password that may later
 * bind them to one. An idle reservation is released again. Refusals carry the protocol's own code.
 */

public interface ReservationDao {
    /**
     * @return Released names that may still be on hold, also after a restart.
     */

    List<HoldRow> findHolds();

    /**
     * @param accountId An account.
     * @return Its website password's hash, or null once a key holds the account.
     */

    String findCredential(long accountId);

    /**
     * Reserves a name.
     * @param name The free spelling.
     * @param credential The website password's hash.
     * @return The new account, or null when the name was taken meanwhile.
     */

    AccountRow insert(String name, String credential);

    /**
     * Lets a name go, for another one or for good.
     * @param hold The previous spelling and how long it stays on hold.
     * @param nextName The new spelling, empty to delete the account.
     * @param session The digest of the current website session.
     * @param credentialDigest The digest of the password hash the website checked, for a deletion.
     */

    void release(HoldRow hold, String nextName, String session, String credentialDigest);

    /**
     * Releases the idle reservations on the next page, so one kept account never blocks the queue.
     * @param now The time to check idleness against.
     * @param kept Accounts to leave alone, whatever their age.
     * @return The released names.
     */

    List<String> deleteIdle(Instant now, LongPredicate kept);

    /**
     * Notes a website sign-in.
     * @param accountId The account signing in.
     * @param credential The password hash the website checked.
     * @param now When it signed in.
     * @return Whether that is still the account's password.
     */

    boolean signIn(long accountId, String credential, Instant now);

    /**
     * Replaces a website password.
     * @param accountId The account.
     * @param credential The new hash.
     * @param now When the website changed it.
     */

    void updateCredential(long accountId, String credential, Instant now);

    /**
     * Keeps a reservation while a staff grant or a ban on it is not published yet.
     * @param accountId The account.
     */

    void protect(long accountId);

    /**
     * Ends protections the published policy now covers itself.
     * @param accountIds The accounts.
     */

    void unprotect(Set<Long> accountIds);
}
