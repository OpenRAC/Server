package com.openrac.server.system;

import java.util.Locale;

/**
 * What a server process runs: a registered region, a local hub and region, or just the game service.
 */

public enum Mode {
    ALL, // A region and the hub it registers with, in one process.
    REGION, // Lobbies and game rooms, registered with the hub at HUB_ADDRESS.
    STANDALONE, // Listed independently.
    PRIVATE, // Invite by address only.
    API; // Administrative HTTPS service only.

    /**
     * @return Whether to initialize a client, resolve a hub address and register.
     */

    public boolean registers() {
        return this == ALL || this == REGION;
    }

    /**
     * Reads a mode from the setting.
     * @param name The setting's value, in any case.
     * @return The mode, or REGION for a value that names none.
     */

    public static Mode get(String name) {
        for (Mode mode : values()) {
            // Settings are written in lower case, but any case reads.
            if (mode.name().equalsIgnoreCase(name.strip())) return mode;
        }

        return REGION;
    }

    /**
     * @return The name as the setting writes it.
     */

    public String getName() {
        return name().toLowerCase(Locale.ROOT);
    }
}
