package com.openrac.common.database.history;

import com.openrac.common.database.Sql;
import com.openrac.common.database.stats.GameRow;
import com.openrac.common.net.packets.model.party.GameResult;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;

/**
 * The games and game_players tables.
 */

public final class PostgresGameHistoryDao implements GameHistoryDao {
    private final Sql sql;

    /**
     * @param sql The transaction, or the pool.
     */

    public PostgresGameHistoryDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param filter Which games to find.
     * @param limit The most rows.
     * @return Games with their players, newest first.
     */

    @Override
    public List<GameRow> findAll(MatchFilter filter, int limit) {
        List<GameRow> games = sql.queryAll("""
                SELECT id, ended_at, region, server, family, name, mode, map, duration_seconds, winning_team FROM games
                WHERE (? = 0 OR id = ?) AND (? = '' OR family = ?) AND (? = -1 OR map = ?) AND (? = -1 OR mode = ?)
                AND ended_at >= ? AND ended_at < ? AND (? = 0 OR EXISTS (SELECT 1 FROM game_players p WHERE p.game_id = games.id AND account_id = ?))
                ORDER BY ended_at DESC LIMIT ?
                """, PostgresGameHistoryDao::read, filter.id(), filter.id(), filter.family(), filter.family(), filter.map(), filter.map(),
                filter.mode(), filter.mode(), new Timestamp(filter.from()), new Timestamp(filter.to()), filter.account(), filter.account(), limit);
        return games.stream().map(this::withPlayers).toList();
    }

    /**
     * @param game A game without its scoreboard.
     * @return The same game with every player's line, in slot order.
     */

    private GameRow withPlayers(GameRow game) {
        List<GameResult.Player> players = sql.queryAll("""
                SELECT account_id, name, team, kills, deaths, score, won FROM game_players WHERE game_id = ? ORDER BY slot
                """, row -> new GameResult.Player(row.getLong(1), row.getString(2), row.getInt(3), row.getInt(4), row.getInt(5), row.getInt(6),
                        row.getBoolean(7)), game.id());
        GameResult result = game.result();
        return new GameRow(game.id(), game.ended(), game.region(), game.server(), new GameResult(result.family(), result.name(), result.mode(),
                result.map(), result.duration(), result.winningTeam(), players));
    }

    /**
     * @param row The result, at the row.
     * @return The game, without its players.
     */

    private static GameRow read(ResultSet row) throws SQLException {
        return new GameRow(row.getLong(1), row.getTimestamp(2).getTime(), row.getString(3), row.getString(4),
                new GameResult(row.getString(5), row.getString(6), row.getInt(7), row.getInt(8), row.getInt(9), row.getInt(10), List.of()));
    }
}
