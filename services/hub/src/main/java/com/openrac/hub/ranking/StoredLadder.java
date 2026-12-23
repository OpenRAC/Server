package com.openrac.hub.ranking;

import com.openrac.common.database.stats.LadderPage;
import com.openrac.common.database.stats.LadderPosition;
import com.openrac.common.database.stats.StatsDao;
import com.openrac.common.database.stats.TotalsRow;

/**
 * A ladder the games write themselves, as they did on the original service.
 * @param stats Where the hub keeps it.
 * @param family The game family.
 * @param type The game's ladder type.
 */

public record StoredLadder(StatsDao stats, String family, int type) implements Ladder {
    /**
     * @param account A hub account id.
     * @return Its totals over reported games.
     */

    @Override
    public TotalsRow getTotals(long account) {
        return stats.findTotals(account, family);
    }

    /**
     * @param account A hub account id.
     * @return The values its game wrote, or null.
     */

    @Override
    public int[] getStats(long account) {
        return stats.findLadder(account, family, type);
    }

    /**
     * @param column The value to sort by.
     * @param descending Whether the highest value comes first.
     * @param start The first position, from 1.
     * @param count The most rows.
     * @return One page.
     */

    @Override
    public LadderPage getPage(int column, boolean descending, int start, int count) {
        return stats.findLadderPage(family, type, column, descending, start, count);
    }

    /**
     * @param account A hub account id.
     * @param column The value to sort by.
     * @param descending Whether the highest value comes first.
     * @return Its position, and how many accounts the ladder holds.
     */

    @Override
    public LadderPosition getPosition(long account, int column, boolean descending) {
        return stats.findLadderPosition(account, family, type, column, descending);
    }
}
