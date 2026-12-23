package com.openrac.common.ranking;

import com.openrac.common.system.constants.LadderConstants;
import com.openrac.common.system.constants.StatsConstants;

/**
 * One account's totals over its signed matches. Game servers store it as JSON under these names.
 * @param root The account's player key.
 * @param points Its points.
 * @param games Finished games.
 * @param wins Games it won.
 * @param kills Players it killed.
 * @param deaths Times it died.
 * @param suicides Times it killed itself.
 * @param partials Games it did not finish, or without an opponent that counts.
 * @param played How long it played, in milliseconds.
 */

public record Rank(String root, int points, int games, int wins, int kills, int deaths, int suicides, int partials, long played) {
    /**
     * @param root The account's player key.
     * @return An account without a match.
     */

    static Rank create(String root) {
        return new Rank(root, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    /**
     * @param column A verified column, as the game sorts its ladder by.
     * @return Its value, zero for a column nobody verifies.
     */

    int getValue(int column) {
        return switch (column) {
            case 0 -> points;
            case 1 -> games;
            case 2 -> wins;
            case 3 -> kills;
            case 4 -> deaths;
            case 5 -> suicides;
            case 6 -> kills - suicides;
            case 7 -> partials;
            case 8 -> (int) Math.min(Integer.MAX_VALUE, played / 1000);
            default -> 0;
        };
    }

    /**
     * @return A full row of the game's own ladder. Unused values stay zero.
     */

    public int[] getLadder() {
        int[] stats = new int[StatsConstants.MAX_LADDER_STATS];

        for (int column = 0; column < LadderConstants.COLUMNS; column++) stats[column] = getValue(column);

        return stats;
    }
}
