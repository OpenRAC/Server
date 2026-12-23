package com.openrac.server.database;

import com.openrac.server.system.constants.ModSetConstants;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The mod sets behind short codes. Reading a set refreshes its time to live, so a party's code stays
 * alive, and past the capacity the set read longest ago goes. The same set always gets the same
 * code. Every method locks the store: Netty's workers and the saving thread share it.
 */

public class ModSetStore {
    private static final SecureRandom random = new SecureRandom();

    private final int capacity;
    private final long timeToLive; // Milliseconds since the last read.

    private final LongSupplier clock;
    private final Supplier<String> codes;

    // Oldest read first: the order eviction goes in.
    private final LinkedHashMap<String, StoredModSet> sets = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<String, String> codeByHash = new HashMap<>();

    /**
     * Creates a store on the wall clock, its size and time to live from the environment.
     */

    public ModSetStore() {
        this(ModSetConstants.MODSET_CAPACITY, TimeUnit.DAYS.toMillis(ModSetConstants.MODSET_TTL_DAYS), System::currentTimeMillis, ModSetStore::createCode);
    }

    /**
     * Creates a store.
     * @param capacity The most sets kept.
     * @param timeToLive Milliseconds a set lives after its last read.
     * @param clock The time in milliseconds.
     * @param codes Makes a new code.
     */

    public ModSetStore(int capacity, long timeToLive, LongSupplier clock, Supplier<String> codes) {
        this.capacity = capacity;
        this.timeToLive = timeToLive;
        this.clock = clock;
        this.codes = codes;
    }

    /**
     * Reads back what {@link #save} wrote. A set that no longer passes the checks is skipped.
     * @param file The file; a missing one leaves the store empty.
     * @throws IOException If it cannot be read.
     */

    public synchronized void load(Path file) throws IOException {
        // The first start has nothing to load.
        if (!Files.exists(file)) return;

        ModSetFile.read(file).forEach((code, set) -> {
            sets.put(code, set);
            codeByHash.put(set.getHash(), code);
        });

        sweep();
    }

    /**
     * Writes every live set to a file, replacing it in one step.
     * @param file The file.
     * @throws IOException If it cannot be written.
     */

    public synchronized void save(Path file) throws IOException {
        sweep();

        ModSetFile.write(file, sets);
    }

    /**
     * Keeps a checked set.
     * @param body The compressed set.
     * @param hash Its canonical hash.
     * @return Its code: the code it already has, when it is stored.
     */

    public synchronized String put(byte[] body, String hash) {
        long now = clock.getAsLong();
        String known = codeByHash.get(hash);

        // The same set keeps its code; storing it counts as a read.
        if (known != null && read(known, now) != null) return known;

        String code = findFreeCode(now);

        sets.put(code, new StoredModSet(body, hash, now));
        codeByHash.put(hash, code);

        trim();

        return code;
    }

    /**
     * Fetches a set and refreshes its time to live.
     * @param code The code.
     * @return The compressed set, or null when the code is unknown or has expired.
     */

    public synchronized byte[] get(String code) {
        StoredModSet set = read(code, clock.getAsLong());

        // An unknown code and an expired one read the same.
        return set == null ? null : set.getBody();
    }

    /**
     * Drops every expired set.
     */

    public synchronized void sweep() {
        long now = clock.getAsLong();
        Iterator<StoredModSet> entries = sets.values().iterator();

        while (entries.hasNext()) {
            StoredModSet set = entries.next();

            // A set read within its time stays.
            if (now - set.getReadAt() <= timeToLive) continue;

            codeByHash.remove(set.getHash());
            entries.remove();
        }
    }

    /**
     * Finds a live set, marking it read.
     * @param code The code.
     * @param now The time.
     * @return The set, or null.
     */

    private StoredModSet read(String code, long now) {
        StoredModSet set = sets.get(code);

        // Nobody stored this code, or it has long expired.
        if (set == null) return null;

        // Expiry is checked here too: the sweep only runs now and then.
        if (now - set.getReadAt() > timeToLive) {
            sets.remove(code);
            codeByHash.remove(set.getHash());
            return null;
        }

        set.setReadAt(now);

        return set;
    }

    /**
     * Makes a code no live set has.
     * @param now The time.
     * @return The code.
     */

    private String findFreeCode(long now) {
        while (true) {
            String code = codes.get();

            // 40 random bits rarely collide, but a taken code stays untouched.
            if (read(code, now) == null) return code;
        }
    }

    /**
     * Evicts the sets read longest ago until the store fits its capacity.
     */

    private void trim() {
        Iterator<StoredModSet> entries = sets.values().iterator();

        while (sets.size() > capacity && entries.hasNext()) {
            codeByHash.remove(entries.next().getHash());
            entries.remove();
        }
    }

    /**
     * Makes a code. A clash with a live one is the caller's to notice.
     * @return A random code of the party alphabet, which has no characters that read alike.
     */

    private static String createCode() {
        String alphabet = ModSetConstants.CODE_ALPHABET;
        StringBuilder code = new StringBuilder();

        for (int i = 0; i < ModSetConstants.MODSET_CODE_LENGTH; i++) code.append(alphabet.charAt(random.nextInt(alphabet.length())));

        return code.toString();
    }

    /**
     * @return How many sets are stored.
     */

    public synchronized int getSize() {
        return sets.size();
    }
}
