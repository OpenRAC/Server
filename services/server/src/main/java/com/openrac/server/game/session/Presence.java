package com.openrac.server.game.session;

import com.openrac.common.utils.Clock;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Whether a player is here, silent, loading a map or gone, when it was last heard from, and the
 * token that takes a dropped session back. Every connection and datagram loop writes it and the
 * sweep reads it, so its fields are volatile and nothing here needs a lock.
 */

public final class Presence {
    private static final SecureRandom random = new SecureRandom();

    private final long resumeToken = random.nextLong(); // Proves a RESUME came from this session's client.

    private volatile boolean away; // Its connection dropped and its slot waits for it.
    private volatile long awayAt; // Clock.now() of the drop.
    private volatile long heardAt = Clock.now(); // Clock.now() of the last packet or datagram.

    private volatile long loadingUntil; // Clock.now() until which silence is a map load, not a drop.
    private volatile long loads;
    private final AtomicLong activity = new AtomicLong();

    /**
     * Notes that something came from the client.
     */

    public void touch() {
        activity.incrementAndGet();
        touchCheck();
    }

    /**
     * Records a check packet without counting it as other traffic.
     */

    public void touchCheck() {
        heardAt = Clock.now();
    }

    /**
     * Marks the connection gone, keeping the session for its client to come back to.
     * @param now The time of the drop, as Clock.now().
     */

    public void leave(long now) {
        away = true;
        awayAt = now;
    }

    /**
     * Marks the player back on a new connection.
     */

    void comeBack() {
        away = false;
        heardAt = Clock.now();
    }

    /**
     * @param token A resume token.
     * @return Its bytes, for the comparison.
     */

    private static byte[] encode(long token) {
        return ByteBuffer.allocate(Long.BYTES).putLong(token).array();
    }

    /**
     * Compares a token whole, as only the token keeps a stranger out of the slot.
     * @param token The token a connection shows.
     * @return Whether it is this session's.
     */

    public boolean isResumedBy(long token) {
        return MessageDigest.isEqual(encode(token), encode(resumeToken));
    }

    /**
     * @return Whether the connection dropped and the slot waits.
     */

    public boolean isAway() {
        return away;
    }

    /**
     * @param now The time, as Clock.now().
     * @return Whether the client said it is loading and may be silent until later.
     */

    public boolean isLoading(long now) {
        return now < loadingUntil;
    }

    /**
     * @param now The time, as Clock.now().
     * @param limit The longest silence allowed, in seconds.
     * @return Whether the client has been silent for that long.
     */

    public boolean isQuiet(long now, int limit) {
        return now - heardAt >= limit * 1000L;
    }

    /**
     * @param now The time, as Clock.now().
     * @param limit The longest absence allowed, in seconds.
     * @return Whether the connection dropped at least that long ago.
     */

    public boolean isGone(long now, int limit) {
        return away && now - awayAt >= limit * 1000L;
    }

    /**
     * @return The secret token that takes this session back.
     */

    public long getResumeToken() {
        return resumeToken;
    }

    /**
     * @return When the connection dropped, as Clock.now().
     */

    public long getAwayAt() {
        return awayAt;
    }

    /**
     * @return A change counter for traffic outside the data check.
     */

    public long getActivity() {
        return activity.get();
    }

    /**
     * @return The number of map loads announced on this session.
     */

    public long getLoads() {
        return loads;
    }

    /**
     * @param until Clock.now() until which silence is a map load, 0 for none.
     */

    public void setLoadingUntil(long until) {
        // Zero ends a load rather than starting one.
        if (until > 0) loads++;

        loadingUntil = until;
    }
}
