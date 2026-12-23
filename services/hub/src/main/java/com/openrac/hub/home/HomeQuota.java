package com.openrac.hub.home;

import com.openrac.hub.accounts.identity.NameLog;
import com.openrac.hub.accounts.identity.Profile;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

/** Count retained roots once across primary homes, mirror slots and redirects. */
final class HomeQuota {
    private final Set<String> roots = new HashSet<>();
    private final int limit;
    private final boolean local;
    private final NameLog log;

    HomeQuota(NameLog log, int limit, boolean local) {
        this.log = log;
        this.limit = Math.max(0, limit);
        this.local = local;
    }

    void remember(String root) {
        roots.add(root);
    }

    boolean fits(Collection<String> changes) {
        int added = 0;
        for (String root : changes) {
            if (roots.contains(root)) continue;
            if (++added > limit - roots.size()) return false;
        }
        return true;
    }

    void foreign(String root) {
        Profile account = log.profile(root);
        ProfileStore.require(!local || account != null && !account.deleted(), "home");
        ProfileStore.require(fits(Set.of(root)), "quota");
    }

    static void profile(String profile, String blob, String backup) {
        ProfileStore.require(profile != null && blob != null && backup != null, "invalid");
        int size = profile.getBytes(StandardCharsets.UTF_8).length + blob.getBytes(StandardCharsets.UTF_8).length
                + backup.getBytes(StandardCharsets.UTF_8).length;
        ProfileStore.require(size <= 4096, "quota");
    }
}
