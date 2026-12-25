package com.openrac.api.service.history;

import com.openrac.api.database.Storage;
import com.openrac.api.model.message.history.RankingResponse;
import com.openrac.api.net.http.ApiException;
import com.openrac.common.database.Sql;
import com.openrac.common.database.results.VerifiedRankingRow;
import com.openrac.common.model.games.OnlineGame;

/**
 * Shows the ladder that counts signed results only.
 */

public final class RankingService {
    private final Storage storage;

    /**
     * @param storage Holds the ladder.
     */

    public RankingService(Storage storage) {
        this.storage = storage;
    }

    /**
     * @param sql The request's transaction.
     * @param account A player.
     * @param game The game whose ladder it is.
     * @return Its place. Players with the same points share one.
     */

    public RankingResponse getRanking(Sql sql, long account, OnlineGame game) {
        VerifiedRankingRow rank = storage.getResults(sql).findRanking(account, game.getFamily());
        // Unsigned results never stand in for a missing rank.
        if (rank == null) throw ApiException.missing();

        return new RankingResponse(rank.account(), rank.position(), rank.total(), rank.points(), rank.games(), rank.wins(), rank.kills(), rank.deaths(),
                rank.suicides(), rank.partials(), rank.playedMs());
    }
}
