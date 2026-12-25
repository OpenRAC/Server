package com.openrac.common.database.web;

import com.openrac.common.model.games.OnlineGame;

import java.util.List;

/**
 * A finished game, without signatures or server addresses.
 * @param id The hub's number, or the UUID of a signed result.
 * @param game Which game was played.
 * @param ended When it ended, in milliseconds.
 * @param map The map, as the game numbers its levels.
 * @param mode The mode, as the game numbers its rule sets.
 * @param duration How long it ran, in seconds.
 * @param players The scoreboard, in slot order.
 */

public record WebGameRow(String id, OnlineGame game, long ended, int map, int mode, int duration, List<WebGamePlayerRow> players) {

    /**
     * @param accountId An account.
     * @return Whether it is on the scoreboard.
     */

    public boolean hasPlayer(long accountId) {
        return players.stream().anyMatch(player -> player.accountId() == accountId);
    }
}
