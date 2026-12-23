package com.openrac.common.system.constants;

/**
 * The game's own stats formats, and the most rows one answer carries.
 */

public class StatsConstants {
    public static final int MAX_LADDER_STATS = 100; // A Medius ladder row holds 100 values.
    public static final int POINTS_COLUMN = 0; // Where a ladder row holds the points.
    public static final int MAX_CAREER_BYTES = 256; // A Medius career blob is 256 bytes.
    public static final int MAX_LADDER_PAGE = 32; // Rows per ladder page, within one frame.
    public static final int MAX_RESULT_PLAYERS = 32; // Scoreboard lines in one game result.
    public static final int MAX_FAMILY_LENGTH = 32;

    public static final int MAX_MEMORY_GAMES = 1_000; // Scoreboards a hub without a database keeps.
}
