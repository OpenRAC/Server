package com.openrac.common.system.constants;

/**
 * What a signed match is worth on the ladder. Every server and hub must project the same totals from
 * the same matches.
 */

public class LadderConstants {
    public static final int COLUMNS = 9; // Verified values at the start of a ladder row.
    public static final int EVERY_MODE = -1; // A ladder across all game modes.

    public static final int MIN_PLAYED_MS = 10_000; // A shorter visit leaves no record.
    public static final int MIN_ELIGIBLE_MS = 30_000; // Points take at least this, and half the match.
    public static final long REPEAT_WINDOW_MS = 86_400_000; // The repeat discount starts over every UTC day.

    // Points against fresh, established opponents.
    public static final int WIN_POINTS = 100;
    public static final int DRAW_POINTS = 40;
    public static final int LOSS_POINTS = 10;
    public static final int QUIT_PENALTY = 10; // For a host that left.

    // An opponent's weight in percent.
    public static final int FULL_WEIGHT = 100;
    public static final int REPEAT_WEIGHT = 25;
    public static final int FULL_HALVES = 2;
    public static final int YOUNG_HALVES = 1;
    public static final int MAX_CREDITED_MEETINGS = 2; // Later meetings on one day earn no win.

    public static final long WIN_UNITS = 10_708_457_760L; // Twice the least common multiple of 1 through 23 opponents.
}
