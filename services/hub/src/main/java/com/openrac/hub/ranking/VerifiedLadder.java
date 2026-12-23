package com.openrac.hub.ranking;

import com.openrac.common.database.stats.LadderPage;
import com.openrac.common.database.stats.LadderPosition;
import com.openrac.common.database.stats.TotalsRow;
import com.openrac.common.ranking.Rank;
import com.openrac.common.ranking.RankingSource;

/**
 * A ladder from signed matches. It ignores the game's ladder type, as every type shows the same
 * verified values.
 * @param source The signed matches' totals.
 */

public record VerifiedLadder(RankingSource source) implements Ladder {
    /**
     * @param account A hub account id.
     * @return Its totals, with points as the score.
     */

    @Override
    public TotalsRow getTotals(long account) {
        Rank rank = source.getRank(account);

        return rank == null ? new TotalsRow(0, 0, 0, 0, 0) : new TotalsRow(rank.games(), rank.wins(), rank.kills(), rank.deaths(), rank.points());
    }

    /**
     * @param account A hub account id.
     * @return Its verified values, or null without a match.
     */

    @Override
    public int[] getStats(long account) {
        Rank rank = source.getRank(account);

        return rank == null ? null : rank.getLadder();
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
        return source.getPage(column, descending, start, count);
    }

    /**
     * @param account A hub account id.
     * @param column The value to sort by.
     * @param descending Whether the highest value comes first.
     * @return Its position, and how many accounts the ladder holds.
     */

    @Override
    public LadderPosition getPosition(long account, int column, boolean descending) {
        return source.getPosition(account, column, descending);
    }
}
