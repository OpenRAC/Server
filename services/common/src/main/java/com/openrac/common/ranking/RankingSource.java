package com.openrac.common.ranking;

import com.openrac.common.database.stats.LadderPage;
import com.openrac.common.database.stats.LadderPosition;

/**
 * Answers the game's ladder from signed matches, on a hub or a standalone server.
 */

public interface RankingSource {
    /**
     * @param account A hub account id.
     * @return Its verified totals, or null without any.
     */

    Rank getRank(long account);

    /**
     * @param column The column to sort by.
     * @param descending Whether larger values rank first.
     * @param start The first position, from 1.
     * @param count The most rows.
     * @return One page of the verified ladder.
     */

    LadderPage getPage(int column, boolean descending, int start, int count);

    /**
     * @param account A hub account id.
     * @param column The column to sort by.
     * @param descending Whether larger values rank first.
     * @return Its position, and how many accounts the verified ladder holds.
     */

    LadderPosition getPosition(long account, int column, boolean descending);
}
