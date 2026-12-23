package com.openrac.api.service.web;

import com.openrac.api.system.constants.WebDirectoryConstants;
import com.openrac.common.database.stats.GameRow;
import com.openrac.common.database.web.WebGamePlayerRow;
import com.openrac.common.database.web.WebGameRow;
import com.openrac.common.database.web.WebScoreRow;
import com.openrac.common.net.packets.model.party.GameResult;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Games a hub in the same process keeps in memory, when it runs without a database.
 */

final class MemoryGameSource extends ListedGameSource {
    private final List<WebGameRow> games;

    /**
     * @param played The hub's recent games.
     */

    MemoryGameSource(List<GameRow> played) {
        games = played.stream().filter(game -> game.result().family().startsWith(WebDirectoryConstants.FAMILY_PREFIX))
                .map(MemoryGameSource::toGame).toList();
    }

    /**
     * @param played A game the hub recorded.
     * @return The same game as the website reads it.
     */

    private static WebGameRow toGame(GameRow played) {
        GameResult result = played.result();
        return new WebGameRow(Long.toString(played.id()), played.ended(), result.map(), result.mode(), result.duration(), result.players().stream()
                .map(player -> new WebGamePlayerRow(player.accountId(), player.team(), player.kills(), player.deaths(), player.score(), player.won()))
                .toList());
    }

    /**
     * @param mode The mode to count, or -1 for every mode.
     * @return Each player's totals by account.
     */

    @Override
    public Map<Long, WebScoreRow> findScores(int mode) {
        Map<Long, WebScoreRow> scores = new HashMap<>();

        for (WebGameRow game : games) {
            // A mode board leaves the other modes out.
            if (mode != WebDirectoryConstants.EVERY_MODE && game.mode() != mode) continue;

            for (WebGamePlayerRow player : game.players()) scores.merge(player.accountId(), WebScoreRow.of(player), WebScoreRow::add);
        }

        return scores;
    }

    /**
     * @return Every retained game, newest first.
     */

    @Override
    protected List<WebGameRow> getGames() {
        return games;
    }
}
