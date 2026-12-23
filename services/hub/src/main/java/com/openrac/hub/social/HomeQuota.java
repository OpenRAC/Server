package com.openrac.hub.social;

import com.openrac.hub.directory.NameLog;
import com.openrac.hub.directory.Profile;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.system.constants.SocialConstants;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

/**
 * Counts retained identities once across primary homes, mirrored homes and redirects.
 */

final class HomeQuota {
    private final Set<String> roots = new HashSet<>();
    private final NameLog log;
    private final int limit;
    private final boolean localOnly;

    /**
     * @param log The directory's identities.
     * @param limit How many identities this hub keeps records for.
     * @param localOnly Whether only identities registered here count as welcome.
     */

    HomeQuota(NameLog log, int limit, boolean localOnly) {
        this.log = log;
        this.limit = Math.max(0, limit);
        this.localOnly = localOnly;
    }

    /**
     * Refuses a home whose public text would not fit a lookup's reply.
     * @param profile The signed list of homes.
     * @param addressBook The signed address book.
     * @param backup The sealed password backup.
     */

    static void requireSize(String profile, String addressBook, String backup) {
        Refusal.INVALID.unless(profile != null && addressBook != null && backup != null);
        int size = getSize(profile) + getSize(addressBook) + getSize(backup);

        Refusal.QUOTA.unless(size <= SocialConstants.MAX_PROFILE_BYTES);
    }

    /**
     * @param text A record.
     * @return Its size on the wire.
     */

    private static int getSize(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    /**
     * @param root An identity this hub keeps a record for.
     */

    void add(String root) {
        roots.add(root);
    }

    /**
     * Refuses a mirrored home or a redirect this hub has no room for.
     * @param root The identity it belongs to.
     */

    void requireForeign(String root) {
        Profile account = log.getProfile(root);

        Refusal.HOME.unless(!localOnly || account != null && !account.deleted());
        Refusal.QUOTA.unless(hasRoom(Set.of(root)));
    }

    /**
     * @param changes Identities about to be stored.
     * @return Whether the new ones among them still fit.
     */

    boolean hasRoom(Collection<String> changes) {
        long added = changes.stream().filter(root -> !roots.contains(root)).count();

        // A full hub still serves the homes it has.
        return added == 0 || added <= limit - roots.size();
    }
}
