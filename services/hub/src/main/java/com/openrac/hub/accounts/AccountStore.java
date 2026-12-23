package com.openrac.hub.accounts;

import com.openrac.hub.accounts.identity.NameLog;
import com.openrac.hub.home.HomeStorage;
import com.openrac.hub.accounts.identity.Profile;

import java.time.Instant;
import java.util.List;

/**
 * Where the hub keeps accounts and their sessions. Every call may block, so the hub only makes them
 * off its event loops. Sessions are found by the hash of their token, never the token itself.
 */

public interface AccountStore {
    /** Private state lives as long as this account database. */
    HomeStorage homes();

    /** A confirmed pair from a legacy export, ordered by numeric id. */
    record Friendship(long first, long second) {}

    /** @return Confirmed legacy pairs awaiting key binding. */
    default List<Friendship> friendships() {
        return List.of();
    }

    /**
     * @param verified Fully replayed public log for an empty account store.
     */

    void restore(NameLog verified);

    /**
     * @return A fresh account id for the first name claim.
     */

    long allocate();

    /**
     * @return Names reserved for password accounts.
     */

    List<String> legacyNames();

    /**
     * @return Verified on replay, in the original hub order.
     */

    List<String> history();

    /**
     * Stores a public revision and updates the owning account together.
     * @param profile The next verified revision.
     * @param sequence The log position.
     * @param entry The exact signed entry.
     */

    void commit(Profile profile, long sequence, String entry);

    /**
     * @param name An account name, in any case.
     * @return The account, or null when nobody has registered the name.
     */

    Account find(String name);

    /**
     * Registers a name.
     * @param name The name as the player typed it.
     * @param passwordHash The password's hash.
     * @return The new account, or null when the name was taken meanwhile.
     */

    Account create(String name, String passwordHash);

    /**
     * Notes a successful login.
     * @param accountId The account that logged in.
     */

    void touch(long accountId);

    /**
     * Starts a session.
     * @param tokenHash The hash of the session's token.
     * @param accountId The account it belongs to.
     * @param expires When the token stops working.
     */

    void addSession(String tokenHash, long accountId, Instant expires);

    /**
     * @param tokenHash The hash of a session's token.
     * @param now The time to check expiry against.
     * @return The session's account, or null when the token is unknown or expired.
     */

    Account findSession(String tokenHash, Instant now);

    /**
     * Ends a session.
     * @param tokenHash The hash of the session's token.
     */

    void removeSession(String tokenHash);

    /**
     * Forgets every expired session.
     * @param now The time to check expiry against.
     */

    void removeExpired(Instant now);
}
