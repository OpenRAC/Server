package com.openrac.server.game.party;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Hands out generation numbers for the whole server. Zero is never one of them, as it tells a
 * client that no match runs. Any thread may ask.
 */

final class GenerationCounter {
    private final AtomicInteger last = new AtomicInteger();

    /**
     * @return The next generation, which skips zero when the counter wraps.
     */

    int next() {
        return last.updateAndGet(value -> value == -1 ? 1 : value + 1);
    }
}
