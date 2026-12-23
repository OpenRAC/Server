package com.openrac.common.system.constants;

/**
 * The public status a game server gives to launcher probes and to the hub's list.
 */

public class StatusConstants {
    public static final int DETAILS_VERSION = 2; // The status layout that carries these details.

    public static final int FLAG_VOICE = 1; // Players may speak here.
    public static final int FLAG_RANKED = 2; // Matches are signed and counted.
    public static final int FLAG_LOCKED = 4; // Joining needs the server's password.
    public static final int KNOWN_FLAGS = 7; // Every flag this layout defines.

    public static final int DESCRIPTION_BYTES = 192; // Longest description, encoded.
    public static final int MAX_PEOPLE = 65_535; // Most seats or administrators a server may claim.
    public static final int ALL_MODES = 7; // One bit per game mode a server offers.
}
