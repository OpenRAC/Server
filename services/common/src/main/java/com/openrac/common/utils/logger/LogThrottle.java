package com.openrac.common.utils.logger;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Lets one line through per interval for a repeating event, and counts the ones it held back, so a
 * flood of drops leaves a few lines with totals rather than one line or thousands. Any thread may
 * use it.
 */

public class LogThrottle {
    private final long interval; // Nanoseconds between lines.

    private final AtomicLong next = new AtomicLong(System.nanoTime()); // When the next line may go.
    private final AtomicLong held = new AtomicLong(); // Events since the last line.

    /**
     * Creates a throttle whose first event is logged at once.
     * @param seconds The seconds between lines.
     */

    public LogThrottle(int seconds) {
        this.interval = TimeUnit.SECONDS.toNanos(Math.max(0, seconds));
    }

    /**
     * Counts an event and says whether it gets a line.
     * @return How many events were held back since the last line, or -1 when this one is held too.
     */

    public long pass() {
        long now = System.nanoTime();
        long due = next.get();

        // Within the interval, or another thread just took this line.
        if (now - due < 0 || !next.compareAndSet(due, now + interval)) {
            held.incrementAndGet();
            return -1;
        }

        return held.getAndSet(0);
    }
}
