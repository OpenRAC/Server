package com.openrac.server.net;

/**
 * One party, one datagram loop. A newcomer waits for a pause, or replaces the oldest continuous
 * speaker after ten seconds. Ties use the lowest slot. Space preemptions to prevent churn.
 */
public final class SpeakerSlots {
    private final int[] sessions = new int[4];
    private final long[] since = new long[4];
    private final long[] last = new long[4];
    private long preempted;
    private boolean swapped;

    boolean take(int id, long now) {
        int free = -1;
        int oldest = 0;
        for (int i = 0; i < sessions.length; i++) {
            if (now - last[i] >= 400_000_000L) sessions[i] = 0;
            if (sessions[i] == id) {
                last[i] = now;
                return true;
            }
            if (sessions[i] == 0 && free == -1) free = i;
            if (since[i] < since[oldest]) oldest = i;
        }
        if (free == -1) {
            if (now - since[oldest] < 10_000_000_000L || (swapped && now - preempted < 1_000_000_000L)) return false;
            preempted = now;
            swapped = true;
            free = oldest;
        }
        sessions[free] = id;
        since[free] = last[free] = now;
        return true;
    }
}
