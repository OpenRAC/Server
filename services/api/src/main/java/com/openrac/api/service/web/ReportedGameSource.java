package com.openrac.api.service.web;

import com.openrac.common.database.Sql;
import com.openrac.common.database.web.WebGameDao;
import com.openrac.common.database.web.WebGameRow;
import com.openrac.common.database.web.WebScoreRow;
import com.openrac.common.model.games.OnlineGame;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Games the hub's servers reported without a signature, from the database.
 */

final class ReportedGameSource implements WebGameSource {
    private static final Pattern gameId = Pattern.compile("[1-9][0-9]{0,17}");
    private final WebGameDao games;

    /**
     * @param sql The request's transaction.
     */

    ReportedGameSource(Sql sql) {
        games = new WebGameDao(sql);
    }

    /**
     * @param game The game to count.
     * @param mode The mode to count, or -1 for every mode.
     * @return Each player's totals by account.
     */

    @Override
    public Map<Long, WebScoreRow> findScores(OnlineGame game, int mode) {
        return games.findScores(game, mode);
    }

    /**
     * @param id A game's number.
     * @return The game, or null when there is none.
     */

    @Override
    public WebGameRow findById(String id) {
        // The UUID of a signed result is not a game here.
        return gameId.matcher(id).matches() ? games.findById(Long.parseLong(id)) : null;
    }

    /**
     * @param accountId A player.
     * @param limit The most games returned.
     * @param offset How many of the newest games to skip.
     * @return The games it played, newest first.
     */

    @Override
    public List<WebGameRow> findByAccount(long accountId, int limit, int offset) {
        return games.findByAccount(accountId, limit, offset);
    }
}
