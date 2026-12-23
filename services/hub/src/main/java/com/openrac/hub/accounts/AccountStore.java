package com.openrac.hub.accounts;

import com.openrac.hub.accounts.identity.NameLog;
import com.openrac.hub.home.HomeStorage;
import com.openrac.hub.accounts.identity.Profile;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.LongPredicate;

/**
 * Where the hub keeps accounts and their sessions. Every call may block, so the hub only makes them
 * off its event loops. Sessions are found by the hash of their token, never the token itself.
 */

public interface AccountStore {
    Duration RESERVATION = Duration.ofDays(60);
    int RESERVATION_BATCH = 32;

    /** @param now Hub time. @param bound Signed accounts, including clan members. @return Released spellings. */

    List<String> expireReservations(Instant now, LongPredicate bound);

    /** A released website name stays unavailable through the normal grace period. */

    record Hold(String name, long account, long until) {}

    /** @return Website names still subject to cooldown. */

    List<Hold> holds();

    /** @param name Reserved spelling. @param hash Website credential only. @return The new account. */

    Account register(String name, String hash);

    /** @param hold Previous spelling. @param next New spelling, empty for deletion.
     * @param session Digest of the current session. @param verifier Digest of the checked hash for deletion.
     */

    void release(Hold hold, String next, String session, String verifier);

    /** @param id Unbound numeric identity. @return The hash usable for migration only. */

    String binding(long id);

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
     * Commit a first binding under the same directory lock as password changes.
     * @param profile First named revision.
     * @param sequence Journal position.
     * @param entry Signed entry.
     * @param verifier Website verifier checked before the transaction.
     */

    default void bind(Profile profile, long sequence, String entry, String verifier) {
        commit(profile, sequence, entry);
    }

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
