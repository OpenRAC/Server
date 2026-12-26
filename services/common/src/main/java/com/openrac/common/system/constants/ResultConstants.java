package com.openrac.common.system.constants;

/**
 * The signed record of a finished game. Every server and hub refuses a match past these limits, so
 * they are part of the format.
 */

public class ResultConstants {
    public static final int RESULT_SCHEMA = 1; // The layout of Up Your Arsenal, which every peer signs and reads.
    public static final int RESULT_LIMIT = 2048; // Longest signed result.
    public static final int SIGNATURE_BYTES = 64; // The end of every envelope, which its receipt repeats.

    // Why a match ended.
    public static final int UNFINISHED = 0; // Nobody saw a final.
    public static final int TIME_LIMIT = 1;
    public static final int FRAG_LIMIT = 2;
    public static final int BASE_DESTROYED = 3;
    public static final int CAPTURE_LIMIT = 4;
    public static final int LAST_REASON = 5; // Decided by score too.

    // How else Deadlocked ends one. The first two reasons are the same.
    public static final int POINT_LIMIT = 4;
    public static final int FLAG_LIMIT = 5;
    public static final int NODE_LIMIT = 6;
    public static final int HILL_LIMIT = 7;
    public static final int LAST_ALIVE = 8;
    public static final int LAST_PRESENT = 9; // Everybody else left.
    public static final int TIME_OVER = 10;

    // Deadlocked's rules in a result: what decides who wins.
    public static final int RULE_TEAMS = 1;
    public static final int RULE_SURVIVOR = 2; // The last one alive wins.
    public static final int RULE_NODES = 4; // Conquest ends with most nodes held.
    public static final int CONQUEST_STEP = 10; // Points one step of its limit is worth.
    public static final int HILL_STEP = 30; // Seconds.
    public static final int LEAVER_POINTS = 21; // Since his last checkpoint, which is 20 seconds old at most.
    public static final int OBJECTIVE_SLACK = 3; // Seconds the game's clock and the server's may differ.

    public static final int NOBODY = -1; // The winner of a draw, or of a match without a final.

    // One match.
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
    public static final int DEADLOCKED_TEAMS = 10;

    // One player's counters: three shorts, then the mode's three columns.
    public static final int ARSENAL_SCORE_BYTES = 9;
    public static final int DEADLOCKED_SCORE_BYTES = 10;

    // How fast anybody can score: a start, then one more per interval.
    public static final int MAX_COUNTER = 32_767;
    public static final int FREE_COUNTS = 10;
    public static final int MS_PER_COUNT = 200;
    public static final int MS_PER_CAPTURE = 1_000;
}
