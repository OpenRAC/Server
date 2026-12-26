package com.openrac.server.net;

import java.util.Random;

/**
 * What one player's line does with everything on it: it can lose, delay and shuffle datagrams, take
 * longer for a while and carry only so much, so that the rest waits its turn as in a real router.
 */

final class LoadWire {
    private static final long LONGEST_QUEUE = 500_000_000L; // Nanoseconds. A router drops what would wait longer.
    private static final double SECOND = 1e9;

    private final LoadLine line;
    private final LoadHitch hitch;
    private final double byteTime; // Nanoseconds a byte takes, zero for any amount at once.
    private final Random random;
    private final Way up = new Way();
    private final Way down = new Way();
    private long hitchAt = Long.MAX_VALUE;

    /**
     * @param plan The run.
     * @param slot The player's place in its room.
     * @param random The player's random numbers.
     */

    LoadWire(LoadPlan plan, int slot, Random random) {
        this.line = plan.getLine(slot);
        this.hitch = plan.hitch();
        // Kilobits a second, and eight bits in a byte.
        this.byteTime = plan.kilobits() > 0 ? 8 * SECOND / (1000.0 * plan.kilobits()) : 0;
        this.random = random;
    }

    /**
     * Puts a datagram on the line.
     * @param isUp Whether it goes to the server.
     * @param size Its bytes with all headers.
     * @return Nanoseconds until it arrives, or -1 when it is lost.
     */

    long pass(boolean isUp, int size) {
        long now = System.nanoTime();
        long queue = queue(isUp ? up : down, size, now, LONGEST_QUEUE);
        long time = line.travel(random);

        // A full router drops it, or the line loses it.
        return queue < 0 || time < 0 ? -1 : queue + time + getExtra(now);
    }

    /**
     * Puts a TCP frame on the line, which keeps the order whatever happens.
     * @param isUp Whether it goes to the server.
     * @param size Its bytes with all headers.
     * @return Its arrival on the same clock as scheduled lane tasks.
     */

    synchronized long passFrame(boolean isUp, int size) {
        long now = System.nanoTime();
        Way way = isUp ? up : down;

        way.arrival = Math.max(way.arrival, now + queue(way, size, now, Long.MAX_VALUE) + line.resend(random) + getExtra(now));

        return way.arrival;
    }

    /**
     * @param way One direction.
     * @param size The bytes to carry.
     * @param now The time.
     * @param longest How long they may wait.
     * @return Nanoseconds until the line has carried them, or -1 when the wait is too long.
     */

    private synchronized long queue(Way way, int size, long now, long longest) {
        // Most runs have lines that carry everything.
        if (byteTime == 0) return 0;

        long start = Math.max(way.busyUntil, now);

        // Then it takes no time from the others either.
        if (start - now > longest) return -1;

        way.busyUntil = start + (long) (byteTime * size);

        return way.busyUntil - now;
    }

    /**
     * @param now The time.
     * @return What everything takes on top at the moment.
     */

    private long getExtra(long now) {
        // Before the match there is no hitch.
        return hitchAt == Long.MAX_VALUE ? 0 : hitch.getExtra(now - hitchAt);
    }

    /**
     * @param time When the line gets slower for a while.
     */

    void setHitchTime(long time) {
        hitchAt = time;
    }

    /**
     * One direction of the line.
     */

    private static final class Way {
        private long busyUntil; // When it has carried everything so far.
        private long arrival; // When the last TCP frame reaches the other end.
    }
}
