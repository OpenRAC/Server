package com.openrac.common.ranking;

import com.openrac.common.database.stats.LadderPage;
import com.openrac.common.database.stats.LadderPosition;
import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.model.results.Match;

import java.util.Collection;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * The ladders of every online game, each from the matches of its own. Its lock lets one thread add
 * matches while others read.
 */

public final class GameRankings implements RankingBook {
    private final Function<String, String> names;
    private final Map<OnlineGame, Rankings> rankings = new EnumMap<>(OnlineGame.class);

    /**
     * @param names Finds the name a player's key shows now.
     */

    public GameRankings(Function<String, String> names) {
        this.names = names;

        for (OnlineGame game : OnlineGame.values()) rankings.put(game, new Rankings());
    }

    /**
     * Works every ladder out again.
     * @param history Validated results of any game.
     * @param youngSlots Each match's new accounts. Null marks a result accepted under the original rules.
     */

    public synchronized void rebuild(Collection<Match> history, Function<Match, Integer> youngSlots) {
        for (OnlineGame game : OnlineGame.values())
            rankings.put(game, Rankings.rebuild(history.stream().filter(match -> match.game() == game).toList(), youngSlots));
    }

    /**
     * Adds the latest match of its game.
     * @param match A validated result.
     * @param youngSlots Its new accounts, one bit per slot, or null under the original rules.
     * @return Only the accounts whose totals changed.
     */

    public synchronized Set<Long> append(Match match, Integer youngSlots) {
        return rankings.get(match.game()).append(match, youngSlots);
    }

    /**
     * @param game A game.
     * @return Every account on its ladder.
     */

    public synchronized Set<Long> getAccounts(OnlineGame game) {
        return rankings.get(game).getRanks().keySet();
    }

    /**
     * @param match A candidate match.
     * @return Whether it can be appended without replaying history.
     */

    public synchronized boolean isNext(Match match) {
        return rankings.get(match.game()).isNext(match);
    }

    /**
     * @param game The game.
     * @return Its ladder, which goes on following new matches.
     */

    @Override
    public RankingSource getRanking(OnlineGame game) {
        return new GameLadder(game);
    }

    /**
     * One game's ladder, read under the lock of all.
     */

    private final class GameLadder implements RankingSource {
        private final OnlineGame game;

        /**
         * @param game The game.
         */

        private GameLadder(OnlineGame game) {
            this.game = game;
        }

        /**
         * @param account A hub account id.
         * @return Its verified totals, or null without any.
         */

        @Override
        public Rank getRank(long account) {
            synchronized (GameRankings.this) {
                return rankings.get(game).getRank(account);
            }
        }

        /**
         * @param column The column to sort by.
         * @param descending Whether larger values rank first.
         * @param start The first position, from 1.
         * @param count The most rows.
         * @return One page of the verified ladder.
         */

        @Override
        public LadderPage getPage(int column, boolean descending, int start, int count) {
            synchronized (GameRankings.this) {
                return rankings.get(game).getPage(column, descending, start, count, names);
            }
        }

        /**
         * @param account A hub account id.
         * @param column The column to sort by.
         * @param descending Whether larger values rank first.
         * @return Its position, and how many accounts the verified ladder holds.
         */

        @Override
        public LadderPosition getPosition(long account, int column, boolean descending) {
            synchronized (GameRankings.this) {
                return rankings.get(game).getPosition(account, column, descending);
            }
        }
    }
}
