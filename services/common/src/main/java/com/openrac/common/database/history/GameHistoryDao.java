package com.openrac.common.database.history;

import com.openrac.common.database.stats.GameRow;

import java.util.List;

/**
 * The scoreboards servers reported.
 */

public interface GameHistoryDao {
    /**
     * @param filter Which games to find.
     * @param limit The most rows.
     * @return Games with their players, newest first.
     */

    List<GameRow> findAll(MatchFilter filter, int limit);
}
