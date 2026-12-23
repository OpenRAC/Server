package com.openrac.api.system.constants;

import com.openrac.common.system.Environment;
import com.openrac.common.system.constants.MenuConstants;

import java.time.Duration;

/**
 * What staff see happening right now, and how often it moves.
 */

public final class LiveConstants {
    public static final boolean METRICS = Environment.getBoolean("ADMIN_METRICS", false);

    public static final int TRAFFIC_INTERVAL_MILLIS = 500;
    public static final int HEARTBEAT_SECONDS = 15;

    public static final long STALE_REPORT = Duration.ofSeconds(30).toMillis(); // A server silent for this long raises an alert.
    public static final Duration ERROR_WINDOW = Duration.ofMinutes(5);
    public static final int ROOM_EVENTS = 200; // Events shown with one room or match.

    public static final long TRUST_INTERVAL = Duration.ofSeconds(5).toMillis();
    public static final long SWEEP_INTERVAL = Duration.ofMinutes(1).toMillis(); // Old reports and actions are deleted this often.

    public static final String LOBBY = "LOBBY"; // Stands for the game of a player who is in no room.

    // Rooms and players, as commands spell them.
    public static final String ROOM_CODE_PATTERN = "[A-Z0-9]{6}";
    public static final int MAX_NOTICE_LENGTH = 2 * MenuConstants.NOTICE_CHARACTERS; // A character may take two of Java's.
    public static final int MAX_NOTICE_KIND_LENGTH = 16;
    public static final int MAX_NOTICE_ACTION_LENGTH = 31;
}
