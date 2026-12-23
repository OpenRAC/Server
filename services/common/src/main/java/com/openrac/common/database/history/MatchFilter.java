package com.openrac.common.database.history;

import com.openrac.common.database.stats.GameRow;
import com.openrac.common.system.constants.DatabaseConstants;

/**
 * Which finished games to find. The same rules apply with and without a database.
 * @param id The game's number, zero for any.
 * @param family The game family, empty for any.
 * @param map The map, or {@link DatabaseConstants#ANY}.
 * @param mode The mode, or {@link DatabaseConstants#ANY}.
 * @param from The earliest end, in milliseconds since 1970.
 * @param to The end must be earlier than this.
 * @param account An account that played, zero for any.
 */

public record MatchFilter(long id, String family, int map, int mode, long from, long to, long account) {
    /**
     * @param account An account.
     * @param now The current time.
     * @return Every game the account played.
     */

    public static MatchFilter byAccount(long account, long now) {
        return new MatchFilter(0, "", DatabaseConstants.ANY, DatabaseConstants.ANY, 0, now + 1, account);
    }

    /**
     * @param game A finished game.
     * @return Whether it passes.
     */

    public boolean matches(GameRow game) {
        boolean sameGame = (id == 0 || id == game.id()) && (family.isEmpty() || family.equals(game.result().family()));
        boolean sameRules = (map == DatabaseConstants.ANY || map == game.result().map()) && (mode == DatabaseConstants.ANY || mode == game.result().mode());
        boolean inRange = game.ended() >= from && game.ended() < to;
        return sameGame && sameRules && inRange && (account == 0 || game.result().players().stream().anyMatch(player -> player.accountId() == account));
    }
}
