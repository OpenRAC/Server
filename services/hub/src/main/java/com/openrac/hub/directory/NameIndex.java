package com.openrac.hub.directory;

import com.google.gson.Gson;
import org.h2.mvstore.MVMap;
import org.h2.mvstore.MVStore;

import com.openrac.hub.system.constants.DirectoryConstants;

import java.util.function.Consumer;

/**
 * Finds a profile by its key, account number, name or device. The maps are sorted and persistent
 * with a bounded page cache, and their names and JSON are the replica file's format.
 */

final class NameIndex {
    private static final Gson json = new Gson();

    private final MVMap<String, String> profiles;
    private final MVMap<Long, String> accounts;
    private final MVMap<String, String> names; // Keyed by skeleton.
    private final MVMap<String, String> devices;

    /**
     * Opens the maps.
     * @param storage The log's storage, whose transactions they share.
     */

    NameIndex(MVStore storage) {
        profiles = storage.openMap("profiles");
        accounts = storage.openMap("accounts");
        names = storage.openMap("names");
        devices = storage.openMap("devices");
    }

    /**
     * Replaces a profile and the entries that point to it.
     * @param before The last revision, or null for a new identity.
     * @param after The next revision.
     * @param removed Whether a moderator took the name, so not even its owner gets it back early.
     * @param now The ordering time.
     */

    void replace(Profile before, Profile after, boolean removed, long now) {
        // A rename or deletion leaves a temporary reservation behind.
        if (before != null) {
            before.devices().forEach(devices::remove);

            // Only a name that actually changed or went away is held.
            if (!before.name().isEmpty() && !before.name().equals(after.name()))
                putHold(new NameHold(before.name(), removed ? DirectoryConstants.EMPTY_HASH : before.root(), now + DirectoryConstants.NAME_HOLD_SECONDS));
        }

        put(after);
    }

    /**
     * @param profile A verified public revision.
     */

    void put(Profile profile) {
        // Numeric ids are never reused, even after account deletion.
        if (profile.id() > 0) accounts.put(profile.id(), profile.root());

        // Only an active claim owns its skeleton indefinitely.
        if (!profile.name().isEmpty()) putHold(new NameHold(profile.name(), profile.root(), Long.MAX_VALUE));

        for (String device : profile.devices()) devices.put(device, profile.root());

        profiles.put(profile.root(), json.toJson(profile));
    }

    /**
     * @param hold A name that is spoken for.
     */

    void putHold(NameHold hold) {
        names.put(Names.getSkeleton(hold.name()), json.toJson(hold));
    }

    /**
     * @param consumer Receives every profile, in key order.
     */

    void forEachProfile(Consumer<Profile> consumer) {
        for (String root : profiles.keySet()) consumer.accept(getProfile(root));
    }

    /**
     * @param consumer Receives every held name, in skeleton order.
     */

    void forEachHold(Consumer<NameHold> consumer) {
        for (String hold : names.values()) consumer.accept(json.fromJson(hold, NameHold.class));
    }

    /**
     * @param name Proposed spelling.
     * @param root Claimant, empty for an old client.
     * @param now Ordering time in seconds.
     * @return Live availability including retained names.
     */

    NameStatus getStatus(String name, String root, long now) {
        // A service name cannot be allocated even before the first claim.
        if (!Names.isAllowed(name)) return NameStatus.INVALID;

        NameHold hold = getHold(name);

        // During the grace period only the former owner can reclaim it.
        if (hold == null || hold.until() <= now || hold.root().equals(root)) return NameStatus.FREE;

        return NameStatus.compare(name, hold.name());
    }

    /**
     * @param root Account public key.
     * @return Its last verified state or null.
     */

    Profile getProfile(String root) {
        return json.fromJson(profiles.get(root), Profile.class);
    }

    /**
     * @param name A spelling.
     * @return What holds its whole confusable family, or null.
     */

    NameHold getHold(String name) {
        return json.fromJson(names.get(Names.getSkeleton(name)), NameHold.class);
    }

    /**
     * @param account A numeric account.
     * @return The identity it was ever given to, or null.
     */

    String getRoot(long account) {
        return accounts.get(account);
    }

    /**
     * @param device A device key.
     * @return Its account or an empty string for an unpaired device.
     */

    String getOwner(String device) {
        return devices.getOrDefault(device, "");
    }

    /**
     * @return How many identities ever registered.
     */

    int getProfileCount() {
        return profiles.size();
    }

    /**
     * @return Highest allocated stats id, including deleted accounts. An empty log has allocated none.
     */

    long getLastAccount() {
        return accounts.isEmpty() ? 0 : accounts.lastKey();
    }
}
