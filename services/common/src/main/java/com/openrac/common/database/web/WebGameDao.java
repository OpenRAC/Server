package com.openrac.common.database.web;

import com.openrac.common.database.Sql;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Finished games of one game series, as its servers reported them.
 */

public final class WebGameDao {
    private final Sql sql;
    private final String familyPattern;

    /**
     * @param sql The runner on the pool or inside a transaction.
     * @param familyPrefix The start of every family in the series.
     */

    public WebGameDao(Sql sql, String familyPrefix) {
        this.sql = sql;
        familyPattern = familyPrefix + "%";
    }

    /**
     * @param mode The mode to count, or -1 for every mode.
     * @return Each player's totals by account.
     */

    public Map<Long, WebScoreRow> findScores(int mode) {
        Map<Long, WebScoreRow> scores = new HashMap<>();

        sql.queryAll("""
                SELECT p.account_id, COUNT(*), SUM(CASE WHEN p.won THEN 1 ELSE 0 END), SUM(p.kills), SUM(p.deaths), SUM(p.score)
                FROM game_players p JOIN games g ON g.id = p.game_id
                WHERE p.account_id IS NOT NULL AND g.family LIKE ? AND (? = -1 OR g.mode = ?)
                GROUP BY p.account_id
                """, row -> scores.put(row.getLong(1), new WebScoreRow(row.getLong(2), row.getLong(3), row.getLong(4), row.getLong(5), row.getLong(6))),
                familyPattern, mode, mode);

        return scores;
    }

    /**
     * @param id The game's number.
     * @return The game, or null when there is none.
     */

    public WebGameRow findById(long id) {
        WebGameRow game = sql.queryOne("SELECT id, ended_at, map, mode, duration_seconds FROM games WHERE family LIKE ? AND id = ?",
                this::read, familyPattern, id);

        // An unknown number has no scoreboard to load.
        return game == null ? null : withPlayers(game);
    }

    /**
     * @param accountId A player.
     * @param limit The most games returned.
     * @param offset How many of the newest games to skip.
     * @return The games it played, newest first.
     */

    public List<WebGameRow> findByAccount(long accountId, int limit, int offset) {
        List<WebGameRow> games = new ArrayList<>();

        for (WebGameRow game : sql.queryAll("""
                SELECT id, ended_at, map, mode, duration_seconds FROM games g WHERE family LIKE ?
                AND EXISTS (SELECT 1 FROM game_players p WHERE p.game_id = g.id AND p.account_id = ?)
                ORDER BY ended_at DESC, id LIMIT ? OFFSET ?
                """, this::read, familyPattern, accountId, limit, offset)) games.add(withPlayers(game));

        return games;
    }

    /**
     * @param game A game without its scoreboard.
     * @return The same game with every line, in slot order.
     */

    private WebGameRow withPlayers(WebGameRow game) {
        List<WebGamePlayerRow> players = sql.queryAll("""
                SELECT account_id, team, kills, deaths, score, won FROM game_players WHERE game_id = ? ORDER BY slot
                """, row -> new WebGamePlayerRow(row.getLong(1), row.getInt(2), row.getInt(3), row.getInt(4), row.getInt(5), row.getBoolean(6)),
                Long.parseLong(game.id()));

        return new WebGameRow(game.id(), game.ended(), game.map(), game.mode(), game.duration(), players);
    }

    /**
     * @param row A result at a game.
     * @return The game without its scoreboard.
     * @throws SQLException When a column cannot be read.
     */

    private WebGameRow read(ResultSet row) throws SQLException {
        return new WebGameRow(row.getString("id"), row.getTimestamp("ended_at").getTime(), row.getInt("map"), row.getInt("mode"),
                row.getInt("duration_seconds"), List.of());
    }
}
