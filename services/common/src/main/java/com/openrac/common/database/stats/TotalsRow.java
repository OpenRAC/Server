package com.openrac.common.database.stats;

/**
 * One row of {@code player_stats}: an account's totals in one family.
 * @param games Games it finished.
 * @param wins Games it was on the winning side of.
 * @param kills Players it killed.
 * @param deaths Times it died.
 * @param score Its scores added up.
 */

public record TotalsRow(int games, int wins, int kills, int deaths, long score) {
    public static final TotalsRow EMPTY = new TotalsRow(0, 0, 0, 0, 0);
}
