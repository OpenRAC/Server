package com.openrac.server.net.datagrams;

import com.openrac.server.system.constants.VoiceConstants;

/**
 * Limits one speaker's voice frames in a sliding window, short bursts included. Only the datagram
 * loop uses it.
 */

final class FrameWindow {
    private final long[] arrivals = new long[VoiceConstants.MAX_FRAMES]; // A ring, the oldest at the next index once full.
    private int next;
    private int count;

    /**
     * Takes one frame if the window has room for it.
     * @param now The current time in nanoseconds.
     * @return True when the datagram is within the rate limit.
     */

    boolean take(long now) {
        // A full ring inside one window means over the limit.
        if (count == arrivals.length && now - arrivals[next] < VoiceConstants.FRAME_WINDOW_NANOS) return false;

        arrivals[next] = now;
        next = (next + 1) % arrivals.length;

        // The count grows until the ring is full.
        if (count < arrivals.length) count++;

        return true;
    }
}
