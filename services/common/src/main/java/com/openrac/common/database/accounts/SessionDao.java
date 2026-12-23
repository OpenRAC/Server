package com.openrac.common.database.accounts;

import java.time.Instant;

/**
 * The game's login sessions. They are found by the hash of their token, never the token itself.
 */

public interface SessionDao {
    /**
     * Starts a session.
     * @param tokenHash The hash of the session's token.
     * @param accountId The account it belongs to.
     * @param expires When the token stops working.
     */

    void insert(String tokenHash, long accountId, Instant expires);

    /**
     * @param tokenHash The hash of a session's token.
     * @param now The time to check expiry against.
     * @return The session's account, or null when the token is unknown or expired.
     */

    AccountRow findAccount(String tokenHash, Instant now);

    /**
     * Ends a session.
     * @param tokenHash The hash of the session's token.
     */

    void delete(String tokenHash);

    /**
     * Forgets every expired session.
     * @param now The time to check expiry against.
     */

    void deleteExpired(Instant now);
}
