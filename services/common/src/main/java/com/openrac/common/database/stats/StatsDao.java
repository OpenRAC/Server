package com.openrac.common.database.stats;

import com.openrac.common.database.accounts.AccountRow;
import com.openrac.common.net.packets.model.party.GameResult;

import java.util.List;

/**
 * Finished games, each account's totals, and the game's own ladder and career stats. Every call may
 * block, so callers stay off the event loops. A ladder sorts by one of its values; ties share a
 * position, and an account without that value counts it as 0.
 */

public interface StatsDao {
    /**
     * Stores a finished game and adds it to its players' totals. Guests (account 0) only get a line.
     * @param region The region of the server that reported it.
     * @param server The name of that server.
     * @param result The game.
     */

    void insertGame(String region, String server, GameResult result);

    /**
     * @param accountId An account.
     * @param family A game family.
     * @return The account's totals in that family, all 0 when it has played none.
     */

    TotalsRow findTotals(long accountId, String family);

    /**
     * @param accountId An account.
     * @return Its totals in every family it has played.
     */

    List<FamilyTotalsRow> findAllTotals(long accountId);

    /**
     * Replaces an account's ladder values.
     * @param account The account writing its own values.
     * @param family The game family.
     * @param type The game's ladder type.
     * @param stats The values, at most 100.
     */

    void saveLadder(AccountRow account, String family, int type, int[] stats);

    /**
     * @param accountId An account.
     * @param family The game family.
     * @param type The game's ladder type.
     * @return Its ladder values, or null when it has written none.
     */

    int[] findLadder(long accountId, String family, int type);

    /**
     * @param accountId An account.
     * @return Its values on every ladder it has written.
     */

    List<FamilyLadderRow> findAllLadders(long accountId);

    /**
     * @param family The game family.
     * @param type The game's ladder type.
     * @param index The value to sort by, from 0.
     * @param descending Whether the highest value comes first.
     * @param start The first position on the page, from 1.
     * @param count The most rows on the page.
     * @return How many accounts the ladder holds, and the page's rows.
     */

    LadderPage findLadderPage(String family, int type, int index, boolean descending, int start, int count);

    /**
     * @param accountId An account.
     * @param family The game family.
     * @param type The game's ladder type.
     * @param index The value to sort by, from 0.
     * @param descending Whether the highest value comes first.
     * @return Its position, 0 when it is not on the ladder, and how many accounts are.
     */

    LadderPosition findLadderPosition(long accountId, String family, int type, int index, boolean descending);

    /**
     * Replaces an account's career bytes.
     * @param accountId The account writing its own bytes.
     * @param family The game family.
     * @param stats The bytes, at most 256.
     */

    void saveCareer(long accountId, String family, byte[] stats);

    /**
     * @param accountId An account.
     * @param family The game family.
     * @return Its career bytes, or null when it has written none.
     */

    byte[] findCareer(long accountId, String family);
}
