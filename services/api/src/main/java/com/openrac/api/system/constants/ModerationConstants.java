package com.openrac.api.system.constants;

import java.time.Duration;

/**
 * Limits of staff decisions about players.
 */

public final class ModerationConstants {
    public static final int MAX_REASON_LENGTH = 512;
    public static final int MAX_NOTE_LENGTH = 2048;
    public static final int MAX_APPEAL_LENGTH = 1024;
    public static final int ID_LENGTH = 36; // Every ban, mute, report and appeal has a UUID.

    public static final int MAX_MUTE_SECONDS = (int) Duration.ofDays(365).toSeconds();
    public static final int MAX_SHORT_BAN_SECONDS = (int) Duration.ofDays(7).toSeconds(); // Longer bans need an administrator.
    public static final long NEVER = Long.MAX_VALUE; // When a permanent ban ends.
    public static final int MAX_BAN_TARGET_LENGTH = 16;
    public static final int MAX_BAN_VALUE_LENGTH = 64;

    public static final long REPORT_RETENTION = Duration.ofDays(90).toMillis(); // Evidence is gone after this, decisions are not.
    public static final long ACTION_RETENTION = Duration.ofDays(365).toMillis();
    public static final long REPORT_GROUP_WINDOW = Duration.ofDays(1).toMillis(); // One case per group of reports within this.
    public static final int MAX_OPEN_CASES = 256; // Per server.
    public static final int MAX_DECISION_LENGTH = 7;

    public static final String GAME_PREFIX_PATTERN = ".+/(24|64)"; // The only networks a game can ban.
    public static final String REGION_ACTION_PATTERN = "[A-Z_]{1,24}";

    public static final int MAX_ROLE_LENGTH = 16;
    public static final int MAX_SERVER_ROLE_LENGTH = 9;
    public static final int MAX_SCOPE_LENGTH = 64;
    public static final int MAX_TIME_LENGTH = 40; // An ISO 8601 time.
}
