package com.openrac.common.database.web;

import com.openrac.common.database.Sql;
import com.openrac.common.model.games.OnlineGame;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Finished games of the online games, as the servers reported them.
 */

public final class WebGameDao {
    private final Sql sql;

    /**
     * @param sql The runner on the pool or inside a transaction.
     */

    public WebGameDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param game The game to count.
     * @param mode The mode to count, or -1 for every mode.
     * @return Each player's totals by account.
     */

    public Map<Long, WebScoreRow> findScores(OnlineGame game, int mode) {
        Map<Long, WebScoreRow> scores = new HashMap<>();

        sql.queryAll("""
                SELECT p.account_id, COUNT(*), SUM(CASE WHEN p.won THEN 1 ELSE 0 END), SUM(p.kills), SUM(p.deaths), SUM(p.score)
                FROM game_players p JOIN games g ON g.id = p.game_id
                WHERE p.account_id IS NOT NULL AND g.family = ANY (?) AND (? = -1 OR g.mode = ?)
                GROUP BY p.account_id
                """, row -> scores.put(row.getLong(1), new WebScoreRow(row.getLong(2), row.getLong(3), row.getLong(4), row.getLong(5), row.getLong(6))),
                game.getFamilies().toArray(String[]::new), mode, mode);

        return scores;
    }

    /**
     * @param id The game's number.
     * @return The game, or null when there is none.
     */

    public WebGameRow findById(long id) {
        WebGameRow game = sql.queryOne("SELECT id, family, ended_at, map, mode, duration_seconds FROM games WHERE family = ANY (?) AND id = ?",
                this::read, getFamilies(), id);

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
                SELECT id, family, ended_at, map, mode, duration_seconds FROM games g WHERE family = ANY (?)
                AND EXISTS (SELECT 1 FROM game_players p WHERE p.game_id = g.id AND p.account_id = ?)
                ORDER BY ended_at DESC, id LIMIT ? OFFSET ?
                """, this::read, getFamilies(), accountId, limit, offset)) games.add(withPlayers(game));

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

        return new WebGameRow(game.id(), game.game(), game.ended(), game.map(), game.mode(), game.duration(), players);
    }

    /**
     * @return The families of every online game.
     */

    private static String[] getFamilies() {
        return Arrays.stream(OnlineGame.values()).flatMap(game -> game.getFamilies().stream()).toArray(String[]::new);
    }

    /**
     * @param row A result at a game.
     * @return The game without its scoreboard.
     * @throws SQLException When a column cannot be read.
     */

    private WebGameRow read(ResultSet row) throws SQLException {
        return new WebGameRow(row.getString("id"), OnlineGame.get(row.getString("family")), row.getTimestamp("ended_at").getTime(), row.getInt("map"), row.getInt("mode"),
                row.getInt("duration_seconds"), List.of());
    }
}
