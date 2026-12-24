package com.openrac.server.system.constants;

import com.openrac.common.system.Environment;

/**
 * The game data check: whether players must pass it, and when a match votes.
 */

public class IntegrityConstants {
    public static final boolean REQUIRE_INTEGRITY = Environment.getBoolean("REQUIRE_INTEGRITY", Constants.OFFICIAL);
    public static final boolean ENFORCE_INTEGRITY = Environment.getBoolean("ENFORCE_INTEGRITY", true); // False: mismatches and ties are only logged.
    public static final String CHECK_REQUIRED = "This server needs the game data check.";
    public static final String OWN_MISMATCH = "Your game data does not match.";
    public static final String PARTY_MISMATCH = "Game data does not match.";

    public static final long PERIOD_MILLIS = 30_000; // Between votes.
    public static final long GRACE_MILLIS = 10_000; // A vote waits this long for replies.
    public static final int SAMPLES = 5; // Places in the game data a challenge may start from.
    public static final int MAX_MISSES = 3; // Challenges in a row a playing client may leave unanswered.

    public static final int DIGEST_BYTES = 16;
    public static final int ANSWER_BYTES = 2 * DIGEST_BYTES; // The digest every disc shares, then the disc's own.
    public static final int NONCE_BYTES = 32;
    public static final int ANSWER_LENGTH = 2 * Integer.BYTES + ANSWER_BYTES; // Match, round and digests.
}
