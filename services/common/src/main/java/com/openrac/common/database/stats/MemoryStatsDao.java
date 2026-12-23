package com.openrac.common.database.stats;

import com.openrac.common.database.accounts.AccountRow;
import com.openrac.common.net.packets.model.party.GameResult;
import com.openrac.common.system.constants.StatsConstants;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Stats kept in memory, beside the memory accounts: gone when the hub stops. A bounded list retains
 * scoreboards for co-located operators.
 */

public final class MemoryStatsDao implements StatsDao {
    private final List<GameRow> games = new ArrayList<>();
    private final Set<Long> participants = new HashSet<>();
    private final Map<Key, TotalsRow> totals = new HashMap<>();
    private final Map<Key, NamedLadder> ladders = new HashMap<>();
    private final Map<Key, byte[]> careers = new HashMap<>();
    private long lastGameId;

    /**
     * Adds a finished game to its players' totals. Guests (account 0) are left out.
     * @param region The region of the server that reported it.
     * @param server The name of that server.
     * @param result The game.
     */

    @Override
    public synchronized void insertGame(String region, String server, GameResult result) {
        // The oldest scoreboard makes room for a new one.
        if (games.size() == StatsConstants.MAX_MEMORY_GAMES) games.removeFirst();

        games.add(new GameRow(++lastGameId, System.currentTimeMillis(), region, server, result));

        for (GameResult.Player player : result.players()) {
            // A guest has no totals to add to.
            if (player.accountId() == 0) continue;

            participants.add(player.accountId());

            Key key = new Key(player.accountId(), result.family(), 0);
            TotalsRow old = totals.getOrDefault(key, TotalsRow.EMPTY);

            // A game on the winning side counts as one win.
            totals.put(key, new TotalsRow(old.games() + 1, old.wins() + (player.won() ? 1 : 0), old.kills() + player.kills(),
                    old.deaths() + player.deaths(), old.score() + player.score()));
        }
    }

    /**
     * @return The retained scoreboards, oldest first.
     */

    public synchronized List<GameRow> findGames() {
        return List.copyOf(games);
    }

    /**
     * @param accountId An account.
     * @param family A game family.
     * @return The account's totals in that family, all 0 when it has played none.
     */

    @Override
    public synchronized TotalsRow findTotals(long accountId, String family) {
        return totals.getOrDefault(new Key(accountId, family, 0), TotalsRow.EMPTY);
    }

    /**
     * @param accountId An account.
     * @return Its totals in every family it has played.
     */

    @Override
    public synchronized List<FamilyTotalsRow> findAllTotals(long accountId) {
        return totals.entrySet().stream().filter(entry -> entry.getKey().accountId() == accountId)
                .map(entry -> new FamilyTotalsRow(entry.getKey().family(), entry.getValue())).toList();
    }

    /**
     * Replaces an account's ladder values.
     * @param account The account writing its own values.
     * @param family The game family.
     * @param type The game's ladder type.
     * @param stats The values, at most 100.
     */

    @Override
    public synchronized void saveLadder(AccountRow account, String family, int type, int[] stats) {
        participants.add(account.id());
        ladders.put(new Key(account.id(), family, type), new NamedLadder(account.name(), stats.clone()));
    }

    /**
     * @param accountId An account.
     * @param family The game family.
     * @param type The game's ladder type.
     * @return Its ladder values, or null when it has written none.
     */

    @Override
    public synchronized int[] findLadder(long accountId, String family, int type) {
        NamedLadder ladder = ladders.get(new Key(accountId, family, type));

        // An account that never wrote has no row.
        return ladder == null ? null : ladder.stats().clone();
    }

    /**
     * @param accountId An account.
     * @return Its values on every ladder it has written.
     */

    @Override
    public synchronized List<FamilyLadderRow> findAllLadders(long accountId) {
        return ladders.entrySet().stream().filter(entry -> entry.getKey().accountId() == accountId)
                .map(entry -> new FamilyLadderRow(entry.getKey().family(), entry.getKey().type(), entry.getValue().stats().clone())).toList();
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
    public synchronized LadderPage findLadderPage(String family, int type, int index, boolean descending, int start, int count) {
        List<LadderRow> ranked = rank(family, type, index, descending);
        int from = Math.min(ranked.size(), start - 1);

        return new LadderPage(ranked.size(), List.copyOf(ranked.subList(from, Math.min(ranked.size(), from + count))));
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
    public synchronized LadderPosition findLadderPosition(long accountId, String family, int type, int index, boolean descending) {
        List<LadderRow> ranked = rank(family, type, index, descending);

        for (LadderRow row : ranked) {
            // Found the account, so its position is known.
            if (row.accountId() == accountId) return new LadderPosition(row.position(), ranked.size());
        }

        return new LadderPosition(0, ranked.size());
    }

    /**
     * Replaces an account's career bytes.
     * @param accountId The account writing its own bytes.
     * @param family The game family.
     * @param stats The bytes, at most 256.
     */

    @Override
    public synchronized void saveCareer(long accountId, String family, byte[] stats) {
        participants.add(accountId);
        careers.put(new Key(accountId, family, 0), stats.clone());
    }

    /**
     * @param accountId An account.
     * @param family The game family.
     * @return Its career bytes, or null when it has written none.
     */

    @Override
    public synchronized byte[] findCareer(long accountId, String family) {
        byte[] stats = careers.get(new Key(accountId, family, 0));

        // An account that never wrote has no bytes.
        return stats == null ? null : stats.clone();
    }

    /**
     * Sorts one ladder by a value and gives each row its position, ties sharing one.
     * @param family The game family.
     * @param type The game's ladder type.
     * @param index The value to sort by.
     * @param descending Whether the highest value comes first.
     * @return Every row of the ladder, in order.
     */

    private List<LadderRow> rank(String family, int type, int index, boolean descending) {
        List<Map.Entry<Key, NamedLadder>> entries = new ArrayList<>();

        for (Map.Entry<Key, NamedLadder> entry : ladders.entrySet()) {
            // Only this family's ladder of this type.
            if (entry.getKey().family().equals(family) && entry.getKey().type() == type) entries.add(entry);
        }

        Comparator<Map.Entry<Key, NamedLadder>> byValue = Comparator.comparingInt(entry -> entry.getValue().getValue(index));

        // The asked direction, then ties by account id as in the database.
        entries.sort((descending ? byValue.reversed() : byValue).thenComparingLong(entry -> entry.getKey().accountId()));

        List<LadderRow> rows = new ArrayList<>();

        for (int i = 0; i < entries.size(); i++) {
            NamedLadder ladder = entries.get(i).getValue();

            // A tie keeps the position of the row above it.
            boolean tied = i > 0 && entries.get(i - 1).getValue().getValue(index) == ladder.getValue(index);
            int position = tied ? rows.get(i - 1).position() : i + 1;

            rows.add(new LadderRow(position, entries.get(i).getKey().accountId(), ladder.name(), ladder.stats().clone()));
        }

        return rows;
    }

    /**
     * @param accountId An account.
     * @return Whether any retained stats belong to it.
     */

    public synchronized boolean hasStats(long accountId) {
        return participants.contains(accountId);
    }

    /**
     * Whose row, in which family, of which ladder type (0 for totals and careers).
     * @param accountId The account.
     * @param family The game family.
     * @param type The ladder type.
     */

    private record Key(long accountId, String family, int type) {}

    /**
     * A ladder row as memory holds it.
     * @param name The account's name, for the pages.
     * @param stats Its values.
     */

    private record NamedLadder(String name, int[] stats) {
        /**
         * @param index The value wanted.
         * @return The value, or 0 past the end of the row.
         */

        private int getValue(int index) {
            // A short row counts its missing values as 0.
            return index < stats.length ? stats[index] : 0;
        }
    }
}
