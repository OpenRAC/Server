package com.openrac.server.party;

import java.security.SecureRandom;

/** A single outstanding TIME nonce. Neither clock nor RTT is supplied by the client. */
public final class Latency {
    private static final SecureRandom random = new SecureRandom();
    private long nonce;
    private long sent;
    private long measured;
    private int rtt = -1;
    private boolean pending;

    /**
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
        if (!pending || answer != nonce || now < sent || now - sent > 10_000) return;
        pending = false;
        measured = now;
        rtt = (int) (now - sent);
    }

    /**
     * @param now Current monotonic time in milliseconds.
     * @return The recent round trip in milliseconds, or minus one.
     */

    public synchronized int sample(long now) {
        return now - measured > 15_000 ? -1 : rtt;
    }
}
