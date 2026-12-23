package com.openrac.server.game.party;

import com.openrac.server.system.constants.RelayConstants;

/**
 * Sorts out one sender's movement in one match generation: what is new, what came twice and what
 * a newer frame has overtaken. Its sequence wraps at 32 bits, independently of the game's byte
 * counter and of the encrypted link's own counter. Only used under the party's own lock.
 */

final class StateWindow {
    private final int[] latest = new int[RelayConstants.LOCAL_PLAYERS]; // Each local player's newest sequence.
    private int locals; // A bit for each local player seen.
    private int highest;
    private long seen; // A bit per sequence up to the highest, itself first.

    /**
     * Decides whether a state frame is new for its source.
     * @param sequence The frame's wrapping sequence number.
     * @param local The local player index, 0 or 1.
     * @return Whether the frame is fresh and not a replay.
     */

    boolean accept(int sequence, int local) {
        int delta = sequence - highest;

        // Never replace newer movement in a legacy TCP outbox.
        if ((locals & 1 << local) != 0 && sequence - latest[local] <= 0) return false;

        // A first or newer frame slides the replay window forward.
        if (seen == 0 || delta > 0) {
            // A jump past the window width discards the old history.
            seen = seen == 0 || delta >= Long.SIZE ? 1 : seen << delta | 1;
            highest = sequence;
        } else {
            // Frames older than the window or already seen are replays.
            if (delta <= -Long.SIZE || (seen & 1L << -delta) != 0) return false;

            seen |= 1L << -delta;
        }

        locals |= 1 << local;
        latest[local] = sequence;

        return true;
    }
}
