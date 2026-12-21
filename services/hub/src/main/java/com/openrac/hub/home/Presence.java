package com.openrac.hub.home;

import java.util.HashMap;
import java.util.Map;

/** One lease per account. A poll covers all confirmed friends, with no server or room fields. */
public final class Presence {
    private final Map<String, Long> seen = new HashMap<>();

    void poll(String root, boolean visible, long now) {
        if (visible) seen.put(root, now);
        else seen.remove(root);
    }

    boolean online(String root, long now) {
        Long last = seen.get(root);
        // Allow one missed 60-second refresh. Clock rollback fails closed.
        if (last != null && last <= now && now - last < 120) return true;
        seen.remove(root);
        return false;
    }
}
