package com.openrac.api.service.web;

import com.openrac.api.database.Storage;
import com.openrac.common.database.Sql;
import com.openrac.common.database.history.MatchFilter;
import com.openrac.common.database.results.ResultDao;
import com.openrac.common.model.results.Match;
import com.openrac.common.model.results.SignedResult;
import com.openrac.common.system.constants.DatabaseConstants;

import java.util.List;

/**
 * Picks the history a page reads: signed results when there are any, else what the servers reported.
 */

public final class WebGameService {
    private static final MatchFilter everyGame = new MatchFilter(0, "", DatabaseConstants.ANY, DatabaseConstants.ANY, 0, Long.MAX_VALUE, 0);

    private final Storage storage;

    /**
     * @param storage Tells a hub database from the in-memory mirror.
     */

    public WebGameService(Storage storage) {
        this.storage = storage;
    }

    /**
     * Opens a history for one request. Reported points never mix with a trusted ladder.
     * @param sql The request's transaction.
     * @return The source every part of the page reads.
     */

    WebGameSource open(Sql sql) {
        ResultDao results = storage.getResults(sql);
        List<Match> matches = results.findAll().stream().map(row -> SignedResult.read(row.envelope()).match()).toList();
        // One signed result is enough to stop trusting reports.
        if (!matches.isEmpty()) return new SignedGameSource(matches, results.findWeights());

        // Only PostgreSQL can add the reports up by itself.
        return storage.isMemory() ? new MemoryGameSource(storage.getGames(sql).findAll(everyGame, Integer.MAX_VALUE)) : new ReportedGameSource(sql);
    }
}
