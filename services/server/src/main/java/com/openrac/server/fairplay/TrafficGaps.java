package com.openrac.server.fairplay;

import java.util.HashMap;
import java.util.Map;

/**
 * Per-match timing under the party lock. Only accepted movement advances the server
 * clock for traffic. A missing packet or activity summary never counts as idle input.
 */
public final class TrafficGaps {
    private static final long SECOND = 1_000_000_000L;
    private final Map<Integer, Stream> streams = new HashMap<>();
    private final Map<Integer, Idle> seats = new HashMap<>();

    /** One connection's last admitted movement timestamp. */

    private static final class Stream {
        long last;
        Long reported;
        long latestGap;
        long priorGap;
        long repeatedUntil;

        Stream(long now) {
            last = now;
        }
    }

    /** Uninterrupted neutral input for one local seat. */

    private static final class Idle {
        long start;
        long last;
        int session;
        boolean reported;
    }

    /** @return Length of a newly observed gap in ms when movement resumes, or zero. */
    public long movement(int session, long now) {
        Stream stream = streams.computeIfAbsent(session, ignored -> new Stream(now));
        long elapsed = now - stream.last;
        stream.last = now;
        if (elapsed >= 3 * SECOND) {
            seats.values().removeIf(idle -> idle.session == session);
            if (stream.priorGap != 0 && now - stream.priorGap <= 60 * SECOND) stream.repeatedUntil = now + 10 * SECOND;
            stream.priorGap = stream.latestGap;
            stream.latestGap = now;
            if (stream.reported == null || now - stream.reported >= 60 * SECOND) {
                stream.reported = now;
                return elapsed / 1_000_000;
            }
        }
        return 0;
    }

    /**
     * @param session Sender id.
     * @param now Monotonic nanoseconds.
     * @return Whether the sender accumulated recent gaps.
     */

    public boolean unstable(int session, long now) {
        Stream stream = streams.get(session);
        return stream != null && stream.repeatedUntil > now;
    }

    /**
     * @param session Target console.
     * @param slot One local seat.
     * @param now Monotonic observation time in nanoseconds.
     * @return Whether neutral input and movement are both still current.
     */

    public boolean idle(int session, int slot, long now) {
        Idle idle = seats.get(slot);
        Stream stream = streams.get(session);
        return idle != null && idle.session == session && idle.reported && now - idle.last <= 8 * SECOND
                && stream != null && now - stream.last < 3 * SECOND;
    }

    /** @return A single two-minute flag for uninterrupted neutral input, timed on receipt. */
    public long activity(int session, int slot, boolean active, long now) {
        Stream stream = streams.get(session);
        if (active || stream == null || now - stream.last >= 3 * SECOND) {
            seats.remove(slot);
            return 0;
        }
        Idle idle = seats.computeIfAbsent(slot, ignored -> new Idle());
        /* Summaries are due every five seconds. Do not bridge loading or a lost summary. */
        if (idle.session != session || now - idle.last > 8 * SECOND) {
            idle.start = now;
            idle.reported = false;
            idle.session = session;
        }
        idle.last = now;
        if (idle.reported || now - idle.start < 120 * SECOND) return 0;

        idle.reported = true;
        return (now - idle.start) / 1_000_000;
    }
}
