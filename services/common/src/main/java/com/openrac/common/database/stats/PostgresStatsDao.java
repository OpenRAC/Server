package com.openrac.common.database.stats;

import com.openrac.common.database.Sql;
import com.openrac.common.database.accounts.AccountRow;
import com.openrac.common.net.packets.model.party.GameResult;

import java.sql.Array;
import java.sql.SQLException;
import java.util.List;

/**
 * Games, totals, ladders and careers in PostgreSQL. A ladder is sorted in the query by one element
 * of its stats array (1-based in SQL, so index + 1).
 */

public final class PostgresStatsDao implements StatsDao {
    // An account without the value counts it as 0.
    private static final String VALUE = "COALESCE(l.stats[?], 0)";

    private final Sql sql;

    /**
     * Creates the Dao.
     * @param sql The runner on the pool, or inside a transaction.
     */

    public PostgresStatsDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * Stores a finished game and adds it to its players' totals, all in one transaction. Guests
     * (account 0) and accounts that no longer exist only get a line.
     * @param region The region of the server that reported it.
     * @param server The name of that server.
     * @param result The game.
     */

    @Override
    public void insertGame(String region, String server, GameResult result) {
        sql.transaction(transaction -> {
            long gameId = transaction.queryOne("""
                    INSERT INTO games (family, region, server, name, mode, map, duration_seconds, winning_team)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id
                    """, row -> row.getLong(1), result.family(), region, server, result.name(), result.mode(), result.map(),
                    result.duration(), result.winningTeam());

            for (int slot = 0; slot < result.players().size(); slot++) {
                GameResult.Player player = result.players().get(slot);

                insertPlayer(transaction, gameId, slot, player);
                addTotals(transaction, result.family(), player);
            }
        });
    }

    /**
     * @param transaction The game's transaction.
     * @param gameId The game's number.
     * @param slot The player's line on the scoreboard.
     * @param player The line.
     */

    private static void insertPlayer(Sql transaction, long gameId, int slot, GameResult.Player player) {
        transaction.update("""
                INSERT INTO game_players (game_id, slot, account_id, name, team, kills, deaths, score, won)
                VALUES (?, ?, (SELECT id FROM accounts WHERE id = ?), ?, ?, ?, ?, ?, ?)
                """, gameId, slot, player.accountId(), player.name(), player.team(), player.kills(), player.deaths(), player.score(), player.won());
    }

    /**
     * Adds one line to its account's totals. Selecting from accounts skips guests and deleted accounts.
     * @param transaction The game's transaction.
     * @param family The game family.
     * @param player The line.
     */

    private static void addTotals(Sql transaction, String family, GameResult.Player player) {
        // A game on the winning side counts as one win.
        int wins = player.won() ? 1 : 0;

        transaction.update("""
                INSERT INTO player_stats (account_id, family, games, wins, kills, deaths, score) SELECT id, ?, 1, ?, ?, ?, ? FROM accounts WHERE id = ?
                ON CONFLICT (account_id, family) DO UPDATE SET games = player_stats.games + 1, wins = player_stats.wins + EXCLUDED.wins,
                    kills = player_stats.kills + EXCLUDED.kills, deaths = player_stats.deaths + EXCLUDED.deaths,
                    score = player_stats.score + EXCLUDED.score, updated_at = now()
                """, family, wins, player.kills(), player.deaths(), player.score(), player.accountId());
    }

    /**
     * @param accountId An account.
     * @param family A game family.
     * @return The account's totals in that family, all 0 when it has played none.
     */

    @Override
    public TotalsRow findTotals(long accountId, String family) {
        TotalsRow totals = sql.queryOne("SELECT games, wins, kills, deaths, score FROM player_stats WHERE account_id = ? AND family = ?",
                row -> new TotalsRow(row.getInt(1), row.getInt(2), row.getInt(3), row.getInt(4), row.getLong(5)), accountId, family);

        // No row means no games yet.
        return totals == null ? TotalsRow.EMPTY : totals;
    }

    /**
     * @param accountId An account.
     * @return Its totals in every family it has played.
     */

    @Override
    public List<FamilyTotalsRow> findAllTotals(long accountId) {
        return sql.queryAll("SELECT family, games, wins, kills, deaths, score FROM player_stats WHERE account_id = ?",
                row -> new FamilyTotalsRow(row.getString(1), new TotalsRow(row.getInt(2), row.getInt(3), row.getInt(4), row.getInt(5), row.getLong(6))), accountId);
    }

    /**
     * Replaces an account's ladder values.
     * @param account The account writing its own values.
     * @param family The game family.
     * @param type The game's ladder type.
     * @param stats The values, at most 100.
     */

    @Override
    public void saveLadder(AccountRow account, String family, int type, int[] stats) {
        sql.update("""
                INSERT INTO ladder_stats (account_id, family, ladder_type, stats) VALUES (?, ?, ?, ?)
                ON CONFLICT (account_id, family, ladder_type) DO UPDATE SET stats = EXCLUDED.stats, updated_at = now()
                """, account.id(), family, type, stats);
    }

    /**
     * @param accountId An account.
     * @param family The game family.
     * @param type The game's ladder type.
     * @return Its ladder values, or null when it has written none.
     */

    @Override
    public int[] findLadder(long accountId, String family, int type) {
        return sql.queryOne("SELECT l.stats FROM ladder_stats l WHERE l.account_id = ? AND l.family = ? AND l.ladder_type = ?",
                row -> readStats(row.getArray(1)), accountId, family, type);
    }

    /**
     * @param accountId An account.
     * @return Its values on every ladder it has written.
     */

    @Override
    public List<FamilyLadderRow> findAllLadders(long accountId) {
        return sql.queryAll("SELECT family, ladder_type, stats FROM ladder_stats WHERE account_id = ?",
                row -> new FamilyLadderRow(row.getString(1), row.getInt(2), readStats(row.getArray(3))), accountId);
    }

    /**
     * @param family The game family.
     * @param type The game's ladder type.
     * @param index The value to sort by, from 0.
     * @param descending Whether the highest value comes first.
     * @param start The first position on the page, from 1.
     * @param count The most rows on the page.
     * @return How many accounts the ladder holds, and the page's rows.
     */

    @Override
    public LadderPage findLadderPage(String family, int type, int index, boolean descending, int start, int count) {
        // The sort follows the game's request.
        String order = VALUE + (descending ? " DESC" : " ASC");
        String query = """
                SELECT * FROM (
                    SELECT RANK() OVER (ORDER BY %1$s) AS position, ROW_NUMBER() OVER (ORDER BY %1$s, l.account_id) AS place, l.account_id, a.name, l.stats
                    FROM ladder_stats l JOIN accounts a ON a.id = l.account_id WHERE l.family = ? AND l.ladder_type = ?
                ) ranked WHERE place >= ? ORDER BY place LIMIT ?
                """.formatted(order);

        List<LadderRow> rows = sql.queryAll(query, row -> new LadderRow(row.getInt("position"), row.getLong("account_id"), row.getString("name"),
                readStats(row.getArray("stats"))), index + 1, index + 1, family, type, start, count);

        return new LadderPage(countLadder(family, type), rows);
    }

    /**
     * @param accountId An account.
     * @param family The game family.
     * @param type The game's ladder type.
     * @param index The value to sort by, from 0.
     * @param descending Whether the highest value comes first.
     * @return Its position, 0 when it is not on the ladder, and how many accounts are.
     */

    @Override
    public LadderPosition findLadderPosition(long accountId, String family, int type, int index, boolean descending) {
        // Better means higher when descending, lower otherwise.
        String better = descending ? ">" : "<";
        String query = """
                SELECT 1 + (SELECT count(*) FROM ladder_stats l WHERE l.family = m.family AND l.ladder_type = m.ladder_type
                    AND %s %s COALESCE(m.stats[?], 0))
                FROM ladder_stats m WHERE m.account_id = ? AND m.family = ? AND m.ladder_type = ?
                """.formatted(VALUE, better);

        Integer position = sql.queryOne(query, row -> row.getInt(1), index + 1, index + 1, accountId, family, type);

        // No row means the account is not on this ladder.
        return new LadderPosition(position == null ? 0 : position, countLadder(family, type));
    }

    /**
     * Replaces an account's career bytes.
     * @param accountId The account writing its own bytes.
     * @param family The game family.
     * @param stats The bytes, at most 256.
     */

    @Override
    public void saveCareer(long accountId, String family, byte[] stats) {
        sql.update("""
                INSERT INTO career_stats (account_id, family, stats) VALUES (?, ?, ?)
                ON CONFLICT (account_id, family) DO UPDATE SET stats = EXCLUDED.stats, updated_at = now()
                """, accountId, family, stats);
    }

    /**
     * @param accountId An account.
     * @param family The game family.
     * @return Its career bytes, or null when it has written none.
     */

    @Override
    public byte[] findCareer(long accountId, String family) {
        return sql.queryOne("SELECT stats FROM career_stats WHERE account_id = ? AND family = ?", row -> row.getBytes(1), accountId, family);
    }

    /**
     * @param family The game family.
     * @param type The game's ladder type.
     * @return How many accounts the ladder holds.
     */

    private int countLadder(String family, int type) {
        return sql.queryOne("SELECT count(*) FROM ladder_stats WHERE family = ? AND ladder_type = ?", row -> row.getInt(1), family, type);
    }

    /**
     * @param array A stats column.
     * @return Its values.
     * @throws SQLException When the array cannot be read.
     */

    private static int[] readStats(Array array) throws SQLException {
        // The driver hands an integer[] column back boxed.
        Integer[] values = (Integer[]) array.getArray();
        int[] stats = new int[values.length];

        for (int i = 0; i < values.length; i++) stats[i] = values[i];

        return stats;
    }
}
