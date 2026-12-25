package com.openrac.common.database.results;

import com.openrac.common.net.packets.values.Receipt;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The signed results of a hub without a database, gone when it stops.
 */

public final class MemoryResultIndexDao implements ResultIndexDao {
    private final Map<UUID, SignedResultRow> results = new HashMap<>();
    private final Map<UUID, Integer> weights = new HashMap<>();
    private final Map<UUID, Map<String, ResultReceiptRow>> receipts = new HashMap<>(); // By match, then by sender, status and signature.
    private final Map<String, Map<Long, RankingRow>> rankings = new HashMap<>(); // By family, then by account.
    private final Set<UUID> deletedMatches = new HashSet<>();
    private final Set<Long> deletedAccounts = new HashSet<>();

    /**
     * @param id A match.
     * @return Its stored result, or null when it is unknown or was deleted.
     */

    @Override
    public synchronized SignedResultRow find(UUID id) {
        return results.get(id);
    }

    /**
     * @param limit The most rows.
     * @param offset How many rows to skip.
     * @return Stored results, newest first.
     */

    @Override
    public synchronized List<SignedResultRow> findAll(int limit, int offset) {
        return results.values().stream().sorted(Comparator.comparingLong(SignedResultRow::ended).reversed().thenComparing(SignedResultRow::id))
                .skip(offset).limit(limit).toList();
    }

    /**
     * @return Every stored result, in any order.
     */

    @Override
    public synchronized List<SignedResultRow> findAll() {
        return List.copyOf(results.values());
    }

    /**
     * @return The new accounts of each match, one bit per slot, whose defeat earns fewer points.
     */

    @Override
    public synchronized Map<UUID, Integer> findWeights() {
        return Map.copyOf(weights);
    }

    /**
     * @param id A match.
     * @param limit The most rows.
     * @param offset How many rows to skip.
     * @return Its deliveries, the latest first.
     */

    @Override
    public synchronized List<ResultReceiptRow> findReceipts(UUID id, int limit, int offset) {
        return receipts.getOrDefault(id, Map.of()).values().stream()
                .sorted(Comparator.comparingLong(ResultReceiptRow::last).reversed().thenComparing(ResultReceiptRow::signature)
                        .thenComparing(ResultReceiptRow::source).thenComparing(receipt -> receipt.status().name()))
                .skip(offset).limit(limit).toList();
    }

    /**
     * @param id A match.
     * @return How many other signatures claimed to be the same match.
     */

    @Override
    public synchronized long countConflicts(UUID id) {
        return receipts.getOrDefault(id, Map.of()).values().stream().filter(receipt -> receipt.status() == Receipt.CONFLICT).count();
    }

    /**
     * @param account An account.
     * @param family A game's shared family.
     * @return Its place on that game's ladder, or null without one.
     */

    @Override
    public synchronized VerifiedRankingRow findRanking(long account, String family) {
        Map<Long, RankingRow> ladder = rankings.getOrDefault(family, Map.of());
        RankingRow row = ladder.get(account);

        // An account without signed results has no place.
        if (row == null) return null;

        int ahead = (int) ladder.values().stream().filter(other -> other.points() > row.points()).count();

        return new VerifiedRankingRow(account, ahead + 1, ladder.size(), row.points(), row.games(), row.wins(), row.kills(), row.deaths(),
                row.suicides(), row.partials(), row.playedMs());
    }

    /**
     * @return Matches that were taken away with one of their players, and may never return.
     */

    @Override
    public synchronized Set<UUID> findDeletedMatches() {
        return new HashSet<>(deletedMatches);
    }

    /**
     * @return Accounts whose matches may never return.
     */

    @Override
    public synchronized Set<Long> findDeletedAccounts() {
        return new HashSet<>(deletedAccounts);
    }

    /**
     * Stores an accepted result.
     * @param result The result.
     * @param youngSlots Its new accounts, one bit per slot.
     * @param update What it changes on the ladder.
     * @param receipt Its first delivery.
     */

    @Override
    public synchronized void insert(SignedResultRow result, int youngSlots, RankingUpdate update, ResultReceiptRow receipt) {
        results.put(result.id(), result);
        weights.put(result.id(), youngSlots);
        saveRankings(update);
        addReceipt(result.id(), receipt);
    }

    /**
     * Counts one more delivery of a match.
     * @param id The match.
     * @param receipt The delivery. Only its last time and its count change an existing row.
     */

    @Override
    public synchronized void addReceipt(UUID id, ResultReceiptRow receipt) {
        receipts.computeIfAbsent(id, ignored -> new HashMap<>())
                .merge(receipt.source() + receipt.status() + receipt.signature(), receipt, (known, next) -> new ResultReceiptRow(known.source(), known.status(),
                        known.issuer(), known.signature(), known.first(), next.last(), known.count() + 1));
    }

    /**
     * Takes results away for good.
     * @param accounts Every deleted account so far.
     * @param matches Every deleted match so far.
     * @param update The ladder without them.
     */

    @Override
    public synchronized void delete(Set<Long> accounts, Set<UUID> matches, RankingUpdate update) {
        deletedAccounts.addAll(accounts);
        deletedMatches.addAll(matches);
        results.keySet().removeAll(matches);
        weights.keySet().removeAll(matches);
        receipts.keySet().removeAll(matches);
        saveRankings(update);
    }

    /**
     * @param update What changes on the ladder.
     */

    @Override
    public synchronized void saveRankings(RankingUpdate update) {
        // Accounts without a match left must disappear.
        if (update.complete()) rankings.clear();

        for (RankingRow row : update.rows()) rankings.computeIfAbsent(row.family(), ignored -> new HashMap<>()).put(row.account(), row);
    }
}
