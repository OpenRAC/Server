package com.openrac.common.system.constants;

/**
 * Sizes, capabilities and lifetimes of the private link between the hub, its servers and the API.
 */

public class AdminConstants {
    public static final String DOMAIN = "openrac-admin-v1:"; // Opens every record signed on this link.

    // READY's capability bits, from the hub to the API.
    public static final int READY_REMOVE_NAME = 1; // The hub takes REMOVE_NAME.
    public static final int READY_SOCIAL_ADDRESS = 2; // Social writes may carry the caller's address digest.

    // A game server's registration bits, acknowledged by the hub.
    public static final int TELEMETRY_V1 = 1; // Heartbeats with sessions, rooms and events.
    public static final int ACTIONS = 2; // Takes staff commands.
    public static final int GAME_ACTIONS = 4; // Sends moderation decisions made in a game.
    public static final int TRUST_SCORES = 8; // Reads trust scores.
    public static final int UI_DESCRIPTIONS = 16; // Publishes its menu files.
    public static final int SERVER_DETAILS = 4096; // STATUS ends with public server details.
    public static final int NAME_SNAPSHOT = 8192; // Copies the name directory from a snapshot.

    // How one message inflates and is cut into frames.
    public static final int CHUNK_BYTES = 60_000; // One fragment, under the frame limit.
    public static final int GAME_ACTION_BYTES = 16 << 10;
    public static final int REPORT_BYTES = 1 << 20;
    public static final int MENU_BYTES = 4 << 20;
    public static final int SNAPSHOT_BYTES = 40 << 20;

    public static final int MAX_MENUS = 16; // Menu files one server publishes.
    public static final int MAX_SCORE = 100; // The best trust score.
    public static final long SCORE_LIFETIME_MS = 30_000; // A trust score older than this admits nobody.
}
