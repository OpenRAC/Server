package com.openrac.server.game.fairplay;

import com.openrac.server.system.constants.FairPlayConstants;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Per-match timing under the party lock. Only accepted movement advances the server
 * clock for traffic. A missing packet or activity summary never counts as idle input.
 */

final class TrafficGaps {
    private final Map<Integer, Stream> streams = new HashMap<>(); // By session id.
    private final Map<Integer, Idle> seats = new HashMap<>(); // By slot.

    /**
     * Notes movement of a console and measures the silence before it.
     * @param session The console's session id.
     * @param now Monotonic nanoseconds.
     * @return Length of a newly observed gap in ms when movement resumes, or zero.
     */

    long movement(int session, long now) {
        Stream stream = streams.computeIfAbsent(session, ignored -> new Stream(now));
        long elapsed = now - stream.last;

        stream.last = now;

        // The usual case: the stream went on.
        if (elapsed < FairPlayConstants.TRAFFIC_GAP) return 0;

        seats.values().removeIf(idle -> idle.session == session);
        stream.addGap(now);

        // One report a minute covers a bad connection.
        if (stream.reported != null && now - stream.reported < FairPlayConstants.GAP_REPORT_INTERVAL) return 0;

        stream.reported = now;

        return TimeUnit.NANOSECONDS.toMillis(elapsed);
    }

    /**
     * Notes a player's activity summary. Neutral input is timed by when its summaries arrive.
     * @param session The console's session id.
     * @param slot One local seat.
     * @param active Whether the player touched anything.
     * @param now Monotonic nanoseconds.
     * @return A single two-minute flag for uninterrupted neutral input in ms, or zero.
     */

    long activity(int session, int slot, boolean active, long now) {
        Stream stream = streams.get(session);

        // Without movement the console may still be loading.
        if (active || stream == null || !stream.isLive(now)) {
            seats.remove(slot);
            return 0;
        }

        Idle idle = seats.computeIfAbsent(slot, ignored -> new Idle());

        // Do not bridge loading or a lost summary.
        if (idle.session != session || !idle.isCurrent(now)) idle.restart(session, now);

        idle.last = now;

        // Each stretch is reported once.
        if (idle.reported || now - idle.start < FairPlayConstants.IDLE_TIME) return 0;

        idle.reported = true;

        return TimeUnit.NANOSECONDS.toMillis(now - idle.start);
    }

    /**
     * @param session Sender id.
     * @param now Monotonic nanoseconds.
     * @return Whether the sender accumulated recent gaps.
     */

    boolean unstable(int session, long now) {
        Stream stream = streams.get(session);

        return stream != null && stream.repeatedUntil > now;
    }

    /**
     * @param session Target console.
     * @param slot One local seat.
     * @param now Monotonic observation time in nanoseconds.
     * @return Whether neutral input and movement are both still current.
     */

    boolean idle(int session, int slot, long now) {
        Idle idle = seats.get(slot);
        Stream stream = streams.get(session);

        return idle != null && idle.session == session && idle.reported && idle.isCurrent(now) && stream != null && stream.isLive(now);
    }

    /** One connection's last admitted movement timestamp, and its last two gaps. */

    private static final class Stream {
        private long last;
        private Long reported; // Null until a gap was reported.
        private long latestGap;
        private long priorGap;
        private long repeatedUntil;

        /**
         * @param now Monotonic nanoseconds of the first movement.
         */

        Stream(long now) {
            last = now;
        }

        /**
         * Notes a gap that just ended.
         * @param now Monotonic nanoseconds.
         */

        void addGap(long now) {
            // The gap before the last one is still recent.
            if (priorGap != 0 && now - priorGap <= FairPlayConstants.GAP_WINDOW) repeatedUntil = now + FairPlayConstants.UNSTABLE_TIME;

            priorGap = latestGap;
            latestGap = now;
        }

        /**
         * @param now Monotonic nanoseconds.
         * @return Whether movement still arrives.
         */

        boolean isLive(long now) {
            return now - last < FairPlayConstants.TRAFFIC_GAP;
        }
    }

    /** Uninterrupted neutral input for one local seat. */

    private static final class Idle {
        private long start;
        private long last;
        private int session;
        private boolean reported;

        /**
         * Starts a new stretch.
         * @param session The console's session id.
         * @param now Monotonic nanoseconds.
         */

        void restart(int session, long now) {
            this.session = session;
            start = now;
            reported = false;
        }

        /**
         * @param now Monotonic nanoseconds.
         * @return Whether the last summary is not overdue.
         */

        boolean isCurrent(long now) {
            return now - last <= FairPlayConstants.SUMMARY_GAP;
        }
    }
}
