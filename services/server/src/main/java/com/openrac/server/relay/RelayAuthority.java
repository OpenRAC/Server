package com.openrac.server.relay;

/**
 * What the server does with a kind only a host sends when a member sends it (RELAY_AUTHORITY).
 */

public enum RelayAuthority {
    OFF, // Relay it unread.
    LOG, // Relay it, count it and log it.
    ENFORCE; // Drop it, count it and log it.

    /**
     * Reads the setting.
     * @param name The setting's value, in any case.
     * @return The mode, or LOG for a value that names none.
     */

    public static RelayAuthority get(String name) {
        for (RelayAuthority mode : values()) {
            // Settings are written in lower case, but any case reads.
            if (mode.name().equalsIgnoreCase(name.strip())) return mode;
        }

        return LOG;
    }
}
