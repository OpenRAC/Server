package com.openrac.server.system.constants;

import com.openrac.common.system.Environment;

/**
 * Match results and fair play: the file of signed results and which signals are watched.
 */

public final class MatchConstants {
    public static final String RESULT_FILE = Environment.getString("RESULT_FILE", "data/results.mv");
    public static final boolean FAIRPLAY_AFK = Environment.getBoolean("FAIRPLAY_AFK", false); // Flags players who stand still.

    public static final int MAX_HOSTS = 24; // Elections one result can list.
    public static final int MIN_COLUMNS = 8; // The game's own scoreboard has eight.
    public static final int REPORT_HEADER_BYTES = 24; // Match id, host epoch and sequence before a host's report.
    public static final int OBSERVATION_HEADER_BYTES = 10;
    public static final int SCORE_BYTES = 9;
    public static final long HOST_ACTION_WINDOW_MS = 60_000; // A kick this late forfeits the host's own result.

    // The scoreboard in the game's own end of match packet.
    public static final int BROADCAST_BLUE_OFFSET = 16;
    public static final int BROADCAST_RED_OFFSET = 18;
    public static final int BROADCAST_OBJECTIVE_OFFSET = 30;
    public static final int BROADCAST_SCORES_OFFSET = 34;

    // Requests to this server's own ranking, behind the opcode and the family.
    public static final int LADDER_READ_BYTES = Long.BYTES + Integer.BYTES;
    public static final int LADDER_PAGE_BYTES = 2 * Integer.BYTES + 3 * Byte.BYTES;
    public static final int LADDER_POSITION_BYTES = Long.BYTES + Integer.BYTES + 2 * Byte.BYTES;

    // Delivery of signed results.
    public static final long HUB_ACCOUNT = 0; // The hub's number among the accounts a copy goes to.
    public static final int SIGNATURE_BYTES = 64;
    public static final int RESULT_RETRY_SECONDS = 15;
    public static final int RESULT_BATCH = 4; // Copies sent to one destination per retry.
    public static final int CLOSE_LOG_SECONDS = 5; // A stop waits for the store and says so.
}
