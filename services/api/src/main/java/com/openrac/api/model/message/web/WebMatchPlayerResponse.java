package com.openrac.api.model.message.web;

import com.openrac.common.database.web.WebGamePlayerRow;
import com.openrac.common.database.web.WebPlayerRow;

/**
 * One visible line of a scoreboard.
 * @param account The player.
 * @param name Its current name.
 * @param tag The start of its key, or empty.
 * @param team Its team, or -1 in a game without teams.
 * @param kills Players it killed.
 * @param deaths Times it died.
 * @param score Its score as the game counts it.
 * @param won Whether it was on the winning side.
 */

public record WebMatchPlayerResponse(long account, String name, String tag, int team, int kills, int deaths, int score, boolean won) {

    /**
     * @param player The player.
     * @param line Its line of the scoreboard.
     * @return The line under the player's current name.
     */

    public static WebMatchPlayerResponse of(WebPlayerRow player, WebGamePlayerRow line) {
        return new WebMatchPlayerResponse(player.accountId(), player.name(), player.getTag(), line.team(), line.kills(), line.deaths(),
                line.score(), line.won());
    }
}
