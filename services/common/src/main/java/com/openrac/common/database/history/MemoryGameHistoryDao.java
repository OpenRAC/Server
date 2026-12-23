package com.openrac.common.database.history;

import com.openrac.common.database.stats.GameRow;
import com.openrac.common.database.stats.MemoryStatsDao;

import java.util.Comparator;
import java.util.List;

/**
 * The scoreboards a hub without a database still remembers.
 */

public final class MemoryGameHistoryDao implements GameHistoryDao {
    private final MemoryStatsDao stats;

    /**
     * @param stats The hub's own stats.
     */

    public MemoryGameHistoryDao(MemoryStatsDao stats) {
        this.stats = stats;
    }

    /**
     * @param filter Which games to find.
     * @param limit The most rows.
     * @return Games with their players, newest first.
     */

    @Override
    public List<GameRow> findAll(MatchFilter filter, int limit) {
        return stats.findGames().stream().filter(filter::matches).sorted(Comparator.comparingLong(GameRow::ended).reversed()).limit(limit).toList();
    }
}
