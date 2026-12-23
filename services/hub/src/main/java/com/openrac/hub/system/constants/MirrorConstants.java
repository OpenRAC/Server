package com.openrac.hub.system.constants;

import com.openrac.common.system.Environment;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Copies of players' homes on other hubs.
 */

public class MirrorConstants {
    public static final String IMAGE_DOMAIN = "openrac-mirror-v1"; // Opens every image a hub signs.

    public static final int BATCH = 16; // Homes one round delivers.
    public static final int CONNECT_TIMEOUT_MS = 3_000;
    public static final int READ_TIMEOUT_MS = 5_000;
    public static final int MAX_FRAME_LENGTH = 32_768;
    public static final int MAX_NOTICES = 1; // Frames of the hub's own message ahead of an answer.

    /**
     * @return The address players reach this hub on as a home, or empty.
     */

    public static String getAddress() {
        return Environment.getString("HOME_ADDRESS", "");
    }

    /**
     * @return The mirrors this hub delivers to.
     */

    public static Set<String> getDestinations() {
        return split(Environment.getString("HOME_MIRRORS", ""));
    }

    /**
     * @return The hubs whose images this one keeps.
     */

    public static Set<String> getAuthorities() {
        return split(Environment.getString("HOME_AUTHORITIES", ""));
    }

    /**
     * @return How many players may have a home here.
     */

    public static int getMaxPlayers() {
        return Environment.getInt("HOME_MAX_PLAYERS", 100_000);
    }

    /**
     * @return Whether only identities registered here may have one.
     */

    public static boolean isLocalOnly() {
        return Environment.getBoolean("HOME_LOCAL_ONLY", false);
    }

    /**
     * @param list A setting's comma-separated values.
     * @return The values.
     */

    private static Set<String> split(String list) {
        // An unset list names nobody.
        return list.isEmpty() ? Set.of() : new HashSet<>(List.of(list.split(",")));
    }
}
