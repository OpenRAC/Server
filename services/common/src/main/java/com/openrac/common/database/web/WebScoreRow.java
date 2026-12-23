package com.openrac.common.database.web;

/**
 * A player's totals on one board.
 * @param games Games played.
 * @param wins Games won.
 * @param kills Players killed.
 * @param deaths Times it died.
 * @param points The points the board ranks by.
 */

public record WebScoreRow(long games, long wins, long kills, long deaths, long points) {
    public static final WebScoreRow EMPTY = new WebScoreRow(0, 0, 0, 0, 0);

    /**
     * @param line A player's line on one scoreboard.
     * @return The totals of that game alone.
     */

    public static WebScoreRow of(WebGamePlayerRow line) {
        // A lost game still counts as played.
        return new WebScoreRow(1, line.won() ? 1 : 0, line.kills(), line.deaths(), line.score());
    }

    /**
     * @param other Another player's or game's totals.
     * @return Both added together.
     */

    public WebScoreRow add(WebScoreRow other) {
        return new WebScoreRow(games + other.games, wins + other.wins, kills + other.kills, deaths + other.deaths, points + other.points);
    }
}
