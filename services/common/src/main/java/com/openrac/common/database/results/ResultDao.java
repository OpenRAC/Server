package com.openrac.common.database.results;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The signed results the hub accepted, their deliveries and the ladder they add up to. Only the hub
 * writes them, so this only reads.
 */

public interface ResultDao {
    /**
     * @param id A match.
     * @return Its stored result, or null when it is unknown or was deleted.
     */

    SignedResultRow find(UUID id);

    /**
     * @param limit The most rows.
     * @param offset How many rows to skip.
     * @return Stored results, newest first.
     */

    List<SignedResultRow> findAll(int limit, int offset);

    /**
     * @return Every stored result, in any order.
     */

    List<SignedResultRow> findAll();

    /**
     * @return The new accounts of each match, one bit per slot, whose defeat earns fewer points.
     */

    Map<UUID, Integer> findWeights();

    /**
     * @param id A match.
     * @param limit The most rows.
     * @param offset How many rows to skip.
     * @return Its deliveries, the latest first.
     */

    List<ResultReceiptRow> findReceipts(UUID id, int limit, int offset);

    /**
     * @param id A match.
     * @return How many other signatures claimed to be the same match.
     */

    long countConflicts(UUID id);

    /**
     * @param account An account.
     * @param family A game's shared family.
     * @return Its place on that game's ladder, or null without one.
     */

    VerifiedRankingRow findRanking(long account, String family);
}
