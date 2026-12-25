package com.openrac.server.game.maps;

import java.util.concurrent.TimeUnit;

/**
 * The rate all downloads share. Each asks for one piece at a time and is told when it may send it,
 * so they take turns. Downloads run on several event loops, which its monitor keeps apart.
 */

public final class MapThrottle {
    private final double nanosPerByte;
    private final long burstNanos;

    private long next = Long.MIN_VALUE; // When the line is free again, as System.nanoTime().

    /**
     * @param bytesPerSecond The steady rate.
     * @param burst The bytes that may go out at once after a quiet moment.
     */

    public MapThrottle(int bytesPerSecond, int burst) {
        nanosPerByte = TimeUnit.SECONDS.toNanos(1) / (double) bytesPerSecond;
        burstNanos = (long) (burst * nanosPerByte);
    }

    /**
     * Takes a place in the line for one piece.
     * @param bytes The piece's size.
     * @param now The time, as System.nanoTime().
     * @return How long to wait before sending it, in nanoseconds, 0 for not at all.
     */

    public synchronized long reserve(int bytes, long now) {
        // A quiet line saves up one burst, never more.
        if (next == Long.MIN_VALUE || next - now < -burstNanos) next = now - burstNanos;

        next += (long) (bytes * nanosPerByte);

        return Math.max(0, next - now);
    }

    /**
     * Gives back the place of a piece that will not be sent.
     * @param bytes The piece's size.
     */

    public synchronized void giveBack(int bytes) {
        next -= (long) (bytes * nanosPerByte);
    }
}
