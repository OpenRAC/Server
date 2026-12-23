package com.openrac.api.system.constants;

/**
 * How much of the past one answer holds.
 */

public final class HistoryConstants {
    public static final int PROFILE_ROWS = 100; // Of each kind: notes, bans, mutes, kicks, logins.
    public static final int PROFILE_MATCHES = 20;
    public static final int MAX_MATCH_OFFSET = 100_000; // Two histories are merged, so deep pages cost too much.
    public static final String OBSERVED_PREFIX = "live-"; // Marks matches the API saw end itself.
    public static final String RESULT_ID_PATTERN = "[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}";
}
