package com.openrac.server.net;

import java.util.Random;

/**
 * The line between one player and the server, the same in both directions.
 * @param loss The share of datagrams that never arrive.
 * @param delay Nanoseconds every datagram takes one way.
 * @param jitter Nanoseconds it may take on top, at random.
 */

record LoadLine(double loss, long delay, long jitter) {
    private static final long MILLI = 1_000_000L;
    private static final long RESEND = 200 * MILLI; // What TCP waits at least before it sends again.

    /**
     * Reads a line from the command line.
     * @param value Percent lost, milliseconds one way and milliseconds of jitter, such as {@code 2,45,15}.
     * @return The line.
     */

    static LoadLine parse(String value) {
        String[] parts = value.split(",");

        // Leaving one out would be read as something else.
        if (parts.length != 3) throw new IllegalArgumentException("A line is loss in percent, delay and jitter in ms, not " + value + ".");

        return new LoadLine(Double.parseDouble(parts[0]) / 100, (long) (Double.parseDouble(parts[1]) * MILLI), (long) (Double.parseDouble(parts[2]) * MILLI));
    }

    /**
     * @param random The player's random numbers.
     * @return How long a datagram takes, or -1 when it is lost.
     */

    long travel(Random random) {
        // A perfect line needs no dice.
        if (loss > 0 && random.nextDouble() < loss) return -1;

        return delay + (jitter > 0 ? (long) (random.nextDouble() * jitter) : 0);
    }

    /**
     * @param random The player's random numbers.
     * @return How long a TCP segment takes. A lost one is sent again after a while.
     */

    long resend(Random random) {
        long time = travel(random);

        // The round trip and a pause pass before the second try.
        return time < 0 ? 3 * delay + RESEND : time;
    }
}
