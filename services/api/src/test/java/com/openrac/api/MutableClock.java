package com.openrac.api;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * A clock that moves only when a test moves it, so codes and sessions expire on demand.
 */

public final class MutableClock extends Clock {
    private long now = System.currentTimeMillis();

    /**
     * @return UTC, whatever the machine uses.
     */

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    /**
     * @param zone Ignored, because only the instant matters.
     * @return This clock.
     */

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }

    /**
     * @return The simulated time.
     */

    @Override
    public Instant instant() {
        return Instant.ofEpochMilli(now);
    }

    /**
     * @param millis How far to move the clock ahead.
     */

    public void advance(long millis) {
        now += millis;
    }
}
