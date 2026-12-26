package com.openrac.server.game.voice;

import com.openrac.server.system.constants.VoiceConstants;

import java.util.HashMap;
import java.util.Map;

/**
 * Limits how many players of one audience speak at once. A newcomer takes the place of whoever has
 * spoken longest without a pause, and a displaced player has to pause before it competes again.
 * The players can be on different datagram loops, so it has a lock.
 */

public final class SpeakerSlots {
    private final int[] sessions = new int[VoiceConstants.MAX_SPEAKERS]; // Zero for a free slot.
    private final long[] startedAt = new long[VoiceConstants.MAX_SPEAKERS];
    private final long[] heardAt = new long[VoiceConstants.MAX_SPEAKERS];
    private final Map<Integer, Long> displaced = new HashMap<>(); // When each displaced player last tried.

    /**
     * Gives a session a speaking slot, or renews the one it holds.
     * @param id The speaking session's id.
     * @param now The current time in nanoseconds.
     * @return True when the session may speak now.
     */

    public synchronized boolean take(int id, long now) {
        int free = -1;
        int oldest = 0;

        for (int slot = 0; slot < sessions.length; slot++) {
            // A speaker gone quiet gives its place up.
            if (now - heardAt[slot] >= VoiceConstants.SILENCE_NANOS) sessions[slot] = 0;

            // A speaker keeps its slot while it keeps talking.
            if (sessions[slot] == id) {
                heardAt[slot] = now;
                return true;
            }

            // The lowest free slot wins ties.
            if (sessions[slot] == 0 && free == -1) free = slot;

            // The longest continuous speaker is the one to replace.
            if (startedAt[slot] < startedAt[oldest]) oldest = slot;
        }

        // Every slot is taken, so the newcomer must preempt somebody.
        if (free == -1) {
            displaced.values().removeIf(triedAt -> now - triedAt >= VoiceConstants.SILENCE_NANOS);

            // A displaced player that never paused has to wait.
            if (displaced.replace(id, now) != null) return false;

            displaced.put(sessions[oldest], now);
            free = oldest;
        }

        displaced.remove(id);
        sessions[free] = id;
        startedAt[free] = now;
        heardAt[free] = now;

        return true;
    }
}
