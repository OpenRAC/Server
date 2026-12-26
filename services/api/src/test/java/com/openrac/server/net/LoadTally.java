package com.openrac.server.net;

import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLong;

/**
 * How many of the things sent arrived, and how old they were by then.
 */

final class LoadTally {
    private static final int STEP = 100_000; // Nanoseconds a slot is wide.
    private static final int SLOTS = 20_000; // Two seconds, the last one for all older.

    private final AtomicIntegerArray ages = new AtomicIntegerArray(SLOTS);
    private final AtomicLong expected = new AtomicLong();
    private final AtomicLong arrived = new AtomicLong();

    /**
     * @param count How many should arrive.
     */

    void expect(int count) {
        expected.addAndGet(count);
    }

    /**
     * @param age How old something was when it arrived, in nanoseconds.
     */

    void arrive(long age) {
        ages.incrementAndGet((int) Math.clamp(age / STEP, 0, SLOTS - 1));
        arrived.incrementAndGet();
    }

    /**
     * @param share A share of those that arrived, such as 0.99.
     * @return How old they were at most, in milliseconds.
     */

    double getAge(double share) {
        long left = (long) Math.ceil(share * arrived.get());

        // An empty histogram has no measured delay.
        if (left == 0) return 0;

        // The slots are counted off from the youngest.
        for (int i = 0; i < SLOTS; i++) if ((left -= ages.get(i)) <= 0) return (i + 1) * (STEP / 1e6);

        return SLOTS * (STEP / 1e6);
    }

    /**
     * @return The numbers of a run.
     */

    Result getResult() {
        return new Result(expected.get(), arrived.get(), getAge(0.5), getAge(0.95), getAge(0.99));
    }

    /**
     * @param expected How many should have arrived.
     * @param arrived How many did.
     * @param p50 The age of the middle one in milliseconds.
     * @param p95 The age 95 of 100 stayed under.
     * @param p99 The age 99 of 100 stayed under.
     */

    record Result(long expected, long arrived, double p50, double p95, double p99) {}
}
