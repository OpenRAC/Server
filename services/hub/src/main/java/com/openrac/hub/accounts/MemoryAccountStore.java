package com.openrac.hub.accounts;

import com.openrac.hub.accounts.identity.NameLog;
import com.openrac.hub.home.HomeStorage;
import com.openrac.hub.accounts.identity.Profile;
import com.openrac.hub.admin.AdminController;
import com.openrac.identity.PlayerKeys;
import com.openrac.hub.stats.MemoryStatsStore;
import com.openrac.hub.stats.StatsController;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.List;
import java.util.function.LongPredicate;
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
    private final LinkedHashMap<Long, String> bindings = new LinkedHashMap<>();
    private final Set<Long> protectedNames = new HashSet<>();
    private final Map<String, Hold> holds = new HashMap<>();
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
        return byId.values().stream().filter(account -> !keys.containsKey(account.id())).map(Account::name).toList();
    }

    /** @return Released names, including expired holds until the next change. */

    @Override
    public synchronized List<Hold> holds() {
        return List.copyOf(holds.values());
    }

    /** @param name Reserved spelling. @param hash Website hash. @return The unbound account. */

    @Override
    public synchronized Account register(String name, String hash) {
        Account account = create(name, null);
        // A legacy registration can win the unique name.
        if (account != null) bindings.put(account.id(), hash);

        return account;
    }

    /** @param id Account signing in. @param now Time from the hub. */

    public synchronized void signedIn(long id, Instant now) {
        if (!byId.containsKey(id)) throw new IllegalArgumentException("missing");
        if (bindings.containsKey(id)) logins.put(id, now);
    }

    /** @param id Protect a pending staff grant or ban before policy publication. */

    public synchronized void retain(long id) {
        if (!byId.containsKey(id)) throw new IllegalArgumentException("missing");
        if (bindings.containsKey(id)) protectedNames.add(id);
    }

    /** @param retained Acknowledged protections now covered by the current policy. */

    public synchronized void published(Set<Long> retained) {
        protectedNames.removeAll(retained);
    }

    /** Rotate a bounded page so a protected account never blocks the queue. */

    @Override
    public synchronized List<String> expireReservations(Instant now, LongPredicate bound) {
        List<String> released = new ArrayList<>();
        MemoryStatsStore stats = StatsController.memory();
        Instant cutoff = now.minus(RESERVATION);
        int count = Math.min(RESERVATION_BATCH, bindings.size());
        for (int i = 0; i < count; i++) {
            Map.Entry<Long, String> entry = bindings.firstEntry();
            long id = entry.getKey();
            if (logins.getOrDefault(id, created.get(id)).isAfter(cutoff) || bound.test(id)
                    || protectedNames.contains(id) || AdminController.policy().retains(id) || stats != null && stats.hasResults(id)) {
                bindings.putLast(id, entry.getValue());
                continue;
            }
            Account account = byId.remove(id);
            byName.remove(fold(account.name()));
            bindings.remove(id);
            created.remove(id);
            logins.remove(id);
            released.add(account.name());
        }
        return released;
    }

    /** @param id Account being bound. @return Its independent website hash. */

    @Override
    public synchronized String binding(long id) {
        return bindings.get(id);
    }

    /** @param id Unbound account. @param hash Fresh website hash. */

    public synchronized void password(long id, String hash) {
        bindings.replace(id, hash);
    }

    /** @param hold Previous spelling. @param next New spelling, empty for deletion.
     * @param session Digest of the current session. @param verifier Digest of the checked hash for deletion.
     */

    @Override
    public synchronized void release(Hold hold, String next, String session, String verifier) {
        long id = hold.account();
        // A migrated account needs a signed change instead.
        if (!bindings.containsKey(id)) throw new IllegalArgumentException("linked");

        // The API holds its local session lock during a memory deletion.
        if (next.isEmpty() && !PlayerKeys.hash(bindings.get(id)).equals(verifier)) throw new IllegalArgumentException("password");

        holds.put(hold.name(), hold);
        byName.remove(fold(hold.name()));
        byId.remove(id);
        // Deletion also retires the one-time migration credential.
        if (next.isEmpty()) {
            protectedNames.remove(id);
            bindings.remove(id);
            created.remove(id);
            logins.remove(id);
            return;
        }

        Account account = new Account(id, next, null);
        byName.put(fold(next), account);
        byId.put(id, account);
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
        protectedNames.remove(id);
        bindings.remove(id);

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
