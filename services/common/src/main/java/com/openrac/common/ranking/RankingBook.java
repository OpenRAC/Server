package com.openrac.common.ranking;

import com.openrac.common.model.games.OnlineGame;

/**
 * Holds a ladder for each online game, on a hub or a standalone server.
 */

public interface RankingBook {
    /**
     * @param game The game.
     * @return Its ladder, which goes on following new matches.
     */

    RankingSource getRanking(OnlineGame game);
}
