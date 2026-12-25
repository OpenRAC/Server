package com.openrac.api.service.web;

import com.openrac.common.database.web.WebGameRow;
import com.openrac.common.database.web.WebScoreRow;
import com.openrac.common.model.games.OnlineGame;

import java.util.List;
import java.util.Map;

/**
 * One history of finished games. A page reads a single source, so no game counts twice.
 */

interface WebGameSource {
    /**
     * @param game The game to count.
     * @param mode The mode to count, or -1 for every mode.
     * @return Each player's totals by account.
     */

    Map<Long, WebScoreRow> findScores(OnlineGame game, int mode);

    /**
     * @param id A game's id, in this source's own form.
     * @return The game, or null when there is none.
     */

    WebGameRow findById(String id);

    /**
     * @param accountId A player.
     * @param limit The most games returned.
     * @param offset How many of the newest games to skip.
     * @return The games it played, newest first.
     */

    List<WebGameRow> findByAccount(long accountId, int limit, int offset);
}
