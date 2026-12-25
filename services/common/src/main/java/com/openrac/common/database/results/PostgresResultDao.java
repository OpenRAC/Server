package com.openrac.common.database.results;

import com.openrac.common.database.Sql;
import com.openrac.common.net.packets.values.Receipt;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The signed_results, result_receipts, result_weights and verified_rankings tables.
 */

public class PostgresResultDao implements ResultDao {
    private final Sql sql;

    /**
     * @param sql The transaction, or the pool.
     */

    public PostgresResultDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @param id A match.
     * @return Its stored result, or null when it is unknown or was deleted.
     */

    @Override
    public SignedResultRow find(UUID id) {
        return sql.queryOne("SELECT match_id, issuer, ended_ms, envelope FROM signed_results WHERE match_id = ?", PostgresResultDao::read, id);
    }

    /**
     * @param limit The most rows.
     * @param offset How many rows to skip.
     * @return Stored results, newest first.
     */

    @Override
    public List<SignedResultRow> findAll(int limit, int offset) {
        return sql.queryAll("SELECT match_id, issuer, ended_ms, envelope FROM signed_results ORDER BY ended_ms DESC, match_id LIMIT ? OFFSET ?",
                PostgresResultDao::read, limit, offset);
    }

    /**
     * @return Every stored result, in any order.
     */

    @Override
    public List<SignedResultRow> findAll() {
        return sql.queryAll("SELECT match_id, issuer, ended_ms, envelope FROM signed_results", PostgresResultDao::read);
    }

    /**
     * @return The new accounts of each match, one bit per slot, whose defeat earns fewer points.
     */

    @Override
    public Map<UUID, Integer> findWeights() {
        Map<UUID, Integer> weights = new HashMap<>();
        sql.queryAll("SELECT match_id, young_slots FROM result_weights", row -> weights.put(row.getObject(1, UUID.class), row.getInt(2)));
        return weights;
    }

    /**
     * @param id A match.
     * @param limit The most rows.
     * @param offset How many rows to skip.
     * @return Its deliveries, the latest first.
     */

    @Override
    public List<ResultReceiptRow> findReceipts(UUID id, int limit, int offset) {
        return sql.queryAll("""
                SELECT source, status, issuer, signature, first_ms, last_ms, deliveries FROM result_receipts WHERE match_id = ?
                ORDER BY last_ms DESC, signature, source, status LIMIT ? OFFSET ?
                """, row -> new ResultReceiptRow(row.getString(1), Receipt.valueOf(row.getString(2)), row.getString(3), row.getString(4),
                        row.getLong(5), row.getLong(6), row.getLong(7)), id, limit, offset);
    }

    /**
     * @param id A match.
     * @return How many other signatures claimed to be the same match.
     */

    @Override
    public long countConflicts(UUID id) {
        return sql.queryOne("SELECT COUNT(*) FROM result_receipts WHERE match_id = ? AND status = 'CONFLICT'", row -> row.getLong(1), id);
    }

    /**
     * @param account An account.
     * @param family A game's shared family.
     * @return Its place on that game's ladder, or null without one.
     */

    @Override
    public VerifiedRankingRow findRanking(long account, String family) {
        return sql.queryOne("""
                SELECT * FROM (SELECT *, RANK() OVER (ORDER BY points DESC) AS place, COUNT(*) OVER () AS population
                FROM verified_rankings WHERE family = ?) AS ladder WHERE account_id = ?
                """, row -> new VerifiedRankingRow(account, row.getInt("place"), row.getInt("population"), row.getInt("points"), row.getInt("games"),
                        row.getInt("wins"), row.getInt("kills"), row.getInt("deaths"), row.getInt("suicides"), row.getInt("partials"),
                        row.getLong("played_ms")), family, account);
    }

    /**
     * @param row The result, at the row.
     * @return The stored result.
     */

    private static SignedResultRow read(ResultSet row) throws SQLException {
        return new SignedResultRow(row.getObject(1, UUID.class), row.getString(2), row.getLong(3), row.getBytes(4));
    }
}
