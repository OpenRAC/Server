package com.openrac.hub.ranking;

import com.openrac.common.database.stats.LadderPage;
import com.openrac.common.database.stats.LadderPosition;
import com.openrac.common.database.stats.TotalsRow;

/**
 * One ladder of one game family, whoever keeps it: the games themselves, or the hub from signed
 * matches.
 */

public interface Ladder {
    /**
     * @param account A hub account id.
     * @return Its totals, all zero without a game.
     */

    TotalsRow getTotals(long account);

    /**
     * @param account A hub account id.
     * @return Its ladder values, or null without any.
     */

    int[] getStats(long account);

    /**
     * @param column The value to sort by.
     * @param descending Whether the highest value comes first.
     * @param start The first position, from 1.
     * @param count The most rows.
     * @return One page.
     */

    LadderPage getPage(int column, boolean descending, int start, int count);

    /**
     * @param account A hub account id.
     * @param column The value to sort by.
     * @param descending Whether the highest value comes first.
     * @return Its position, and how many accounts the ladder holds.
     */

    LadderPosition getPosition(long account, int column, boolean descending);
}
