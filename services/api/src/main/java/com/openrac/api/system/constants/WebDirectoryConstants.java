package com.openrac.api.system.constants;

/**
 * The website's public pages: page sizes, lengths and the games they cover.
 */

public final class WebDirectoryConstants {
    public static final String FAMILY_PREFIX = "rac3-"; // Every disc region of the game with online play.
    public static final int EVERY_MODE = -1; // A board that counts every rule set.
    public static final int MAX_ROSTER = 32; // Named players per listed server.
    public static final int ROSTER_BATCH = 512; // Accounts read by one query.
    public static final int PROFILE_MATCHES = 10;
    public static final int MAX_SEARCH_LENGTH = 32;
    public static final int MAX_BIO_LENGTH = 160;
    public static final int MAX_VISIBILITY_LENGTH = 7;
    public static final int MAX_APPEAL_LENGTH = 1024;
    public static final int SANCTION_ID_LENGTH = 36;

    /** Holds values only. */

    private WebDirectoryConstants() {}
}
