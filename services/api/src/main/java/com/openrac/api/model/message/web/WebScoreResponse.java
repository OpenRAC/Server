package com.openrac.api.model.message.web;

import com.openrac.common.database.web.WebScoreRow;

/**
 * A player's totals on one board.
 * @param games Games played.
 * @param wins Games won.
 * @param kills Players killed.
 * @param deaths Times it died.
 * @param points The points the board ranks by.
 */

public record WebScoreResponse(long games, long wins, long kills, long deaths, long points) {

    /**
     * @param score The totals.
     * @return The same totals as the website reads them.
     */

    public static WebScoreResponse of(WebScoreRow score) {
        return new WebScoreResponse(score.games(), score.wins(), score.kills(), score.deaths(), score.points());
    }
}
