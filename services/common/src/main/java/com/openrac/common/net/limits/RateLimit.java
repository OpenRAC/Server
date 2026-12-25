package com.openrac.common.net.limits;

/**
 * A token bucket: it allows a burst of up to its capacity, then refills at a steady rate. Each
 * connection holds its own, and only its event loop uses them, so no locking is needed.
 */

public class RateLimit {
    private final double capacity;
    private final double perNano; // Tokens regained per nanosecond.

    private double tokens;
    private long last = System.nanoTime();

    /**
     * Creates a full bucket.
     * @param capacity The most actions allowed in one burst.
     * @param perSecond The actions regained each second.
     */

    public RateLimit(int capacity, double perSecond) {
        this.capacity = capacity;
        this.perNano = perSecond / 1_000_000_000d;

        tokens = capacity;
    }

    /**
     * Spends one action if the bucket allows it.
     * @return Whether the action is within the limit.
     */

    public boolean take() {
        return take(1);
    }

    /**
     * Spends several actions at once if the bucket allows all of them, as bytes of one frame.
     * @param amount The actions to spend.
     * @return Whether they are within the limit; none are spent otherwise.
     */

    public boolean take(int amount) {
        return take(amount, System.nanoTime());
    }

    /**
     * Spends several actions at once, for a caller that has read the clock already.
     * @param amount The actions to spend.
     * @param now The time, as System.nanoTime().
     * @return Whether they are within the limit; none are spent otherwise.
     */

    public boolean take(int amount, long now) {
        tokens = Math.min(capacity, tokens + (now - last) * perNano);
        last = now;

        // A bucket short of the amount refuses until it has refilled.
        if (tokens < amount) return false;

        tokens -= amount;
        return true;
    }
}
