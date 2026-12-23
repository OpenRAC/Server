package com.openrac.hub.system.constants;

/**
 * Limits of a clan, as the game's own clan screens draw it.
 */

public class ClanConstants {
    public static final int MAX_MEMBERS = 16;
    public static final int MAX_CHALLENGES = 16;
    public static final int CHALLENGE_SECONDS = 7 * 86_400;

    public static final String NAME_PATTERN = "[A-Za-z0-9 _-]{1,16}";
    public static final String TAG_PATTERN = "[A-Z0-9]{0,5}";
    public static final String NOTICE_PATTERN = "([0-9a-f]{2}){0,199}"; // Up to 199 characters, in hex.

    public static final long FIRST_REVISION = 1; // Rosters from before revisions share it.
    public static final long MAX_REVISION = 1L << 52; // JSON numbers stay exact below this.
}
