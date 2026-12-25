package com.openrac.common.database.results;

import com.openrac.common.database.Sql;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * The hub's writes to the signed_results, result_receipts, result_weights, result_tombstones,
 * result_deletions and verified_rankings tables. SQL commits before a receipt leaves the service.
 */

public final class PostgresResultIndexDao extends PostgresResultDao implements ResultIndexDao {
    private final Sql sql;

    /**
     * @param sql The runner on the database's pool.
     */

    public PostgresResultIndexDao(Sql sql) {
        super(sql);

        this.sql = sql;
    }

    /**
     * @return Matches that were taken away with one of their players, and may never return.
     */

    @Override
    public Set<UUID> findDeletedMatches() {
        return new HashSet<>(sql.queryAll("SELECT match_id FROM result_tombstones", row -> row.getObject(1, UUID.class)));
    }

    /**
     * @return Accounts whose matches may never return.
     */

    @Override
    public Set<Long> findDeletedAccounts() {
        return new HashSet<>(sql.queryAll("SELECT account_id FROM result_deletions", row -> row.getLong(1)));
    }

    /**
     * Stores an accepted result.
     * @param result The result.
     * @param youngSlots Its new accounts, one bit per slot.
     * @param update What it changes on the ladder.
     * @param receipt Its first delivery.
     */

    @Override
    public void insert(SignedResultRow result, int youngSlots, RankingUpdate update, ResultReceiptRow receipt) {
        sql.transaction(transaction -> {
            transaction.update("INSERT INTO signed_results (match_id, issuer, ended_ms, envelope) VALUES (?, ?, ?, ?)",
                    result.id(), result.issuer(), result.ended(), result.envelope());
            transaction.update("INSERT INTO result_weights (match_id, young_slots) VALUES (?, ?)", result.id(), youngSlots);
            saveRankings(transaction, update);
            addReceipt(transaction, result.id(), receipt);
        });
    }

    /**
     * Counts one more delivery of a match.
     * @param id The match.
     * @param receipt The delivery. Only its last time and its count change an existing row.
     */

    @Override
    public void addReceipt(UUID id, ResultReceiptRow receipt) {
        addReceipt(sql, id, receipt);
    }

    /**
     * @param transaction The runner to use.
     * @param id The match.
     * @param receipt The delivery.
     */

    private static void addReceipt(Sql transaction, UUID id, ResultReceiptRow receipt) {
        transaction.update("""
                INSERT INTO result_receipts VALUES (?, ?, ?, ?, ?, ?, ?, 1)
                ON CONFLICT (match_id, source, status, signature) DO UPDATE
                SET deliveries = result_receipts.deliveries + 1, last_ms = EXCLUDED.last_ms
                """, id, receipt.source(), receipt.status().name(), receipt.issuer(), receipt.signature(), receipt.first(), receipt.last());
    }

    /**
     * Takes results away for good.
     * @param accounts Every deleted account so far.
     * @param matches Every deleted match so far.
     * @param update The ladder without them.
     */

    @Override
    public void delete(Set<Long> accounts, Set<UUID> matches, RankingUpdate update) {
        sql.transaction(transaction -> {
            for (long account : accounts) transaction.update("INSERT INTO result_deletions VALUES (?) ON CONFLICT DO NOTHING", account);

            for (UUID match : matches) {
                transaction.update("INSERT INTO result_tombstones VALUES (?) ON CONFLICT DO NOTHING", match);
                transaction.update("DELETE FROM signed_results WHERE match_id = ?", match);
            }

            saveRankings(transaction, update);
        });
    }

    /**
     * @param update What changes on the ladder.
     */

    @Override
    public void saveRankings(RankingUpdate update) {
        sql.transaction(transaction -> saveRankings(transaction, update));
    }

    /**
     * @param transaction The transaction to write in.
     * @param update What changes on the ladder.
     */

    private static void saveRankings(Sql transaction, RankingUpdate update) {
        // Accounts without a match left must disappear.
        if (update.complete()) transaction.update("DELETE FROM verified_rankings");

        for (RankingRow row : update.rows()) {
            transaction.update("""
                    INSERT INTO verified_rankings VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (account_id, family) DO UPDATE SET points=EXCLUDED.points, games=EXCLUDED.games, wins=EXCLUDED.wins,
                    kills=EXCLUDED.kills, deaths=EXCLUDED.deaths, suicides=EXCLUDED.suicides,
                    partials=EXCLUDED.partials, played_ms=EXCLUDED.played_ms
                    """, row.account(), row.points(), row.games(), row.wins(), row.kills(), row.deaths(), row.suicides(), row.partials(), row.playedMs(),
                    row.family());
        }
    }
}
