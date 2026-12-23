package com.openrac.server.game.session;

import com.openrac.server.system.constants.SessionConstants;

import java.security.SecureRandom;

/**
 * The round trip to one player, measured with a single outstanding nonce in the TIME replies.
 * Neither a clock nor a round trip is ever taken from the client. Its own lock guards it, as other
 * members' threads read the sample.
 */

public final class Latency {
    private static final SecureRandom random = new SecureRandom();

    private long nonce;
    private long sent;
    private long measured;
    private int roundTrip = -1;
    private boolean pending;

    /**
     * Starts a measurement, replacing one still open.
     * @param now Monotonic send time in milliseconds.
     * @return A fresh single-use challenge.
     */

    public synchronized long challenge(long now) {
        sent = now;
        pending = true;
        nonce = random.nextLong();
        return nonce;
    }

    /**
     * Accepts only the outstanding challenge response.
     * @param answer Echoed challenge.
     * @param now Monotonic receipt time in milliseconds.
     */

    public synchronized void echo(long answer, long now) {
        // A guessed, repeated or very late echo measures nothing.
        if (!pending || answer != nonce || now < sent || now - sent > SessionConstants.LATENCY_ANSWER_MILLIS) return;

        pending = false;
        measured = now;
        roundTrip = (int) (now - sent);
    }

    /**
     * @param now Current monotonic time in milliseconds.
     * @return The recent round trip in milliseconds, or minus one.
     */

    public synchronized int getSample(long now) {
        // A stale sample says nothing about the link today.
        return now - measured > SessionConstants.LATENCY_FRESH_MILLIS ? -1 : roundTrip;
    }
}
