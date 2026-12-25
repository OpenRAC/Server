package com.openrac.server.game.maps;

import com.openrac.common.net.limits.RateLimit;
import com.openrac.server.system.constants.MapConstants;

/**
 * The bytes one player may still download: a few files at once, then a slow refill. A player's
 * downloads can sit on different event loops, so every method holds its monitor.
 */

public final class DownloadBudget {
    private final RateLimit bytes = new RateLimit(MapConstants.BUDGET_BYTES, MapConstants.MAP_MAX_BYTES / (double) MapConstants.BUDGET_REFILL_SECONDS);

    /**
     * Spends bytes, if there are enough.
     * @param amount The bytes.
     * @return Whether there were enough. None are spent otherwise.
     */

    public synchronized boolean take(int amount) {
        return bytes.take(amount);
    }

    /**
     * @param amount The bytes a player asks for.
     * @return Whether it may have them all.
     */

    public synchronized boolean covers(int amount) {
        // Bytes are only spent once they are sent.
        if (!bytes.take(amount)) return false;

        return bytes.take(-amount);
    }
}
