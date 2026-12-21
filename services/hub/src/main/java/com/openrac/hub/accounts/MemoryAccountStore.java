package com.openrac.hub.accounts;

import com.openrac.hub.accounts.identity.NameLog;
import com.openrac.hub.home.HomeStorage;
import com.openrac.hub.accounts.identity.Profile;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Accounts kept in memory, for a hub with no database: a LAN party or a private box. Everything is
 * gone when the hub stops. The tests use it too.
 */

public class MemoryAccountStore implements AccountStore {
    private final Map<String, Account> byName = new HashMap<>(); // Keyed by the lower-case name.
    private final Map<Long, Account> byId = new HashMap<>();
    private final Map<String, Held> sessions = new HashMap<>(); // Keyed by token hash.

    private final Map<Long, String> keys = new HashMap<>();
    private final Map<Long, Instant> created = new HashMap<>();
    private final Map<Long, Instant> logins = new HashMap<>();
    private final List<String> log = new ArrayList<>();
    private long nextId = 1;

    private final HomeStorage homes = new HomeStorage(null);

    /** @return The social store paired with this account directory. */

    @Override
    public HomeStorage homes() {
        return homes;
    }

    /**
     * @param verified Fully replayed public log for an empty account store.
     */

    @Override
    public synchronized void restore(NameLog verified) {
        // Never merge a public archive into a password database.
        if (!log.isEmpty() || !byId.isEmpty()) throw new IllegalStateException("Occupied account store.");

        nextId = 1 + verified.rebuild(profile -> {
            // Only named accounts received numeric ids.
            if (profile.id() == 0 || profile.deleted()) return;

            Account account = new Account(profile.id(), profile.display(), null);

            byName.put(fold(account.name()), account);
            byId.put(account.id(), account);
            keys.put(account.id(), profile.root());
            created.put(account.id(), Instant.now());
        });
        for (long index = 1; index <= verified.size(); index++) log.add(verified.entry(index));
    }

    /**
     * @return A fresh account id for the first name claim.
     */

    @Override
    public synchronized long allocate() {
        return nextId++;
    }

    /**
     * @return Names reserved for password accounts.
     */

    @Override
    public synchronized List<String> legacyNames() {
        return byId.values().stream().filter(account -> account.passwordHash() != null).map(Account::name).toList();
    }

    /**
     * @return Verified on replay, in the original hub order.
     */

    @Override
    public synchronized List<String> history() {
        return List.copyOf(log);
    }

    /**
     * Stores a public revision and updates the owning account together.
     * @param profile The next verified revision.
     * @param sequence The log position.
     * @param entry The exact signed entry.
     */

    @Override
    public synchronized void commit(Profile profile, long sequence, String entry) {
        long id = profile.id();
        Account old = byId.get(id);

        // Migration ends every outstanding password session.
        if (old != null) {
            byName.remove(fold(old.name()));
            byId.remove(id);
            sessions.values().removeIf(held -> held.accountId() == id);
        }

        // An unnamed initial device has no ladder row yet.
        if (id != 0 && !profile.deleted()) {
            Account account = new Account(id, profile.display(), null);

            byName.put(fold(account.name()), account);
            byId.put(id, account);
            keys.put(id, profile.root());
            created.putIfAbsent(id, Instant.now());
        }

        log.add(entry);
    }

    /**
     * @param name An account name, in any case.
     * @return The account, or null when nobody has registered the name.
     */

    @Override
    public synchronized Account find(String name) {
        return byName.get(fold(name));
    }

    /**
     * Registers a name.
     * @param name The name as the player typed it.
     * @param passwordHash The password's hash.
     * @return The new account, or null when the name was taken meanwhile.
     */

    @Override
    public synchronized Account create(String name, String passwordHash) {
        // Names are unique in any case, as in the database.
        if (byName.containsKey(fold(name))) return null;

        Account account = new Account(nextId++, name, passwordHash);

        byName.put(fold(name), account);
        byId.put(account.id(), account);
        created.put(account.id(), Instant.now());

        return account;
    }

    /**
     * Records the most recent login for local operators.
     * @param accountId The account that logged in.
     */

    @Override
    public synchronized void touch(long accountId) {
        logins.put(accountId, Instant.now());
    }

    /** @return The co-located hub's ephemeral directory. */

    public synchronized List<Entry> entries() {
        return byId.values().stream().map(account -> new Entry(account, keys.get(account.id()), created.get(account.id()), logins.get(account.id()))).toList();
    }

    /** Local projection used when no PostgreSQL database exists. */

    public record Entry(Account account, String key, Instant created, Instant login) {}

    /**
     * Starts a session.
     * @param tokenHash The hash of the session's token.
     * @param accountId The account it belongs to.
     * @param expires When the token stops working.
     */

    @Override
    public synchronized void addSession(String tokenHash, long accountId, Instant expires) {
        sessions.put(tokenHash, new Held(accountId, expires));
    }

    /**
     * @param tokenHash The hash of a session's token.
     * @param now The time to check expiry against.
     * @return The session's account, or null when the token is unknown or expired.
     */

    @Override
    public synchronized Account findSession(String tokenHash, Instant now) {
        Held held = sessions.get(tokenHash);

        // An expired token reads as unknown until the sweep forgets it.
        if (held == null || !held.expires().isAfter(now)) return null;

        return byId.get(held.accountId());
    }

    /**
     * Ends a session.
     * @param tokenHash The hash of the session's token.
     */

    @Override
    public synchronized void removeSession(String tokenHash) {
        sessions.remove(tokenHash);
    }

    /**
     * Forgets every expired session.
     * @param now The time to check expiry against.
     */

    @Override
    public synchronized void removeExpired(Instant now) {
        sessions.values().removeIf(held -> !held.expires().isAfter(now));
    }

    /**
     * @param name An account name.
     * @return The name as the unique index compares it.
     */

    private static String fold(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    /**
     * A session as memory holds it.
     * @param accountId The account it belongs to.
     * @param expires When its token stops working.
     */

    private record Held(long accountId, Instant expires) {}
}
