package com.openrac.api.service.web;

import com.openrac.common.database.web.WebGameRow;

import java.util.Comparator;
import java.util.List;

/**
 * A source that holds its games as a list rather than in tables.
 */

abstract class ListedGameSource implements WebGameSource {
    private static final Comparator<WebGameRow> newestFirst = Comparator.comparingLong(WebGameRow::ended).reversed().thenComparing(WebGameRow::id);

    /**
     * @param id A game's id, in this source's own form.
     * @return The game, or null when there is none.
     */

    @Override
    public final WebGameRow findById(String id) {
        return getGames().stream().filter(game -> game.id().equals(id)).findFirst().orElse(null);
    }

    /**
     * @param accountId A player.
     * @param limit The most games returned.
     * @param offset How many of the newest games to skip.
     * @return The games it played, newest first.
     */

    @Override
    public final List<WebGameRow> findByAccount(long accountId, int limit, int offset) {
        return getGames().stream().filter(game -> game.hasPlayer(accountId)).sorted(newestFirst).skip(offset).limit(limit).toList();
    }

    /**
     * @return Every game of the source, in any order.
     */

    protected abstract List<WebGameRow> getGames();
}
