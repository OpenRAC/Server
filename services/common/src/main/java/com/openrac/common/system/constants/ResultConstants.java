package com.openrac.common.system.constants;

/**
 * The signed record of a finished game. Every server and hub refuses a match past these limits, so
 * they are part of the format.
 */

public class ResultConstants {
    public static final int RESULT_SCHEMA = 1; // The layout every peer signs and reads.
    public static final int RESULT_LIMIT = 2048; // Longest signed result.
    public static final int SIGNATURE_BYTES = 64; // The end of every envelope, which its receipt repeats.

    // Why a match ended.
    public static final int UNFINISHED = 0; // Nobody saw a final.
    public static final int TIME_LIMIT = 1;
    public static final int FRAG_LIMIT = 2;
    public static final int BASE_DESTROYED = 3;
    public static final int CAPTURE_LIMIT = 4;
    public static final int LAST_REASON = 5; // Decided by score too.
    public static final int NOBODY = -1; // The winner of a draw, or of a match without a final.

    // One match.
    public static final int FIRST_MAP = 40;
    public static final int LAST_MAP = 55;
    public static final int MAX_LIMIT = 255; // The score that ends it.
    public static final int MAX_TEAM_SCORE = 65_535;
    public static final int MAX_DURATION_MS = 21_600_000; // Six hours.
    public static final int CLOCK_SKEW_MS = 60_000; // How far a server's clock may run ahead.

    // Its players.
    public static final int MIN_PLAYERS = 2;
    public static final int MAX_PLAYERS = 24;
    public static final int MAX_CONSOLE_PLAYERS = 2; // Split screen.
    public static final int TEAMS = 2;
    public static final int DEATHMATCH_TEAMS = 8;

    // How fast anybody can score: a start, then one more per interval.
    public static final int MAX_COUNTER = 32_767;
    public static final int FREE_COUNTS = 10;
    public static final int MS_PER_COUNT = 200;
    public static final int MS_PER_CAPTURE = 1_000;
}
