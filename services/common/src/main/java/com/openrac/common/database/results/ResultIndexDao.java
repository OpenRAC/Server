package com.openrac.common.database.results;

import java.util.Set;
import java.util.UUID;

/**
 * The hub's own side of the signed results: it stores what it accepted, how often it arrived and
 * what the ladder became, always together.
 */

public interface ResultIndexDao extends ResultDao {
    /**
     * @return Matches that were taken away with one of their players, and may never return.
     */

    Set<UUID> findDeletedMatches();

    /**
     * @return Accounts whose matches may never return.
     */

    Set<Long> findDeletedAccounts();

    /**
     * Stores an accepted result.
     * @param result The result.
     * @param youngSlots Its new accounts, one bit per slot.
     * @param update What it changes on the ladder.
     * @param receipt Its first delivery.
     */

    void insert(SignedResultRow result, int youngSlots, RankingUpdate update, ResultReceiptRow receipt);

    /**
     * Counts one more delivery of a match.
     * @param id The match.
     * @param receipt The delivery. Only its last time and its count change an existing row.
     */

    void addReceipt(UUID id, ResultReceiptRow receipt);

    /**
     * Takes results away for good.
     * @param accounts Every deleted account so far.
     * @param matches Every deleted match so far.
     * @param update The ladder without them.
     */

    void delete(Set<Long> accounts, Set<UUID> matches, RankingUpdate update);

    /**
     * @param update What changes on the ladder.
     */

    void saveRankings(RankingUpdate update);
}
