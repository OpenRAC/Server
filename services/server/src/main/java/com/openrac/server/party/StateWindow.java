package com.openrac.server.party;

/**
 * One source in one match generation. Sequence arithmetic wraps at 32 bits, independently of
 * the game's byte counter and the authenticated transport's non-wrapping packet counter.
 */
final class StateWindow {
    private int high;
    private long seen;
    private final int[] latest = new int[2];
    private int locals;

    /**
     * Decides whether a state frame is new for its source.
     * @param sequence The frame's wrapping sequence number.
     * @param local The local player index, 0 or 1.
     * @return Whether the frame is fresh and not a replay.
     */

    boolean accept(int sequence, int local) {
        // Never replace newer movement in a legacy TCP outbox.
        if ((locals & (1 << local)) != 0 && sequence - latest[local] <= 0) return false;

        int delta = sequence - high;
        // A first or newer frame slides the replay window forward.
        if (seen == 0 || delta > 0) {
            // A jump past the window width discards the old history.
            seen = seen == 0 || delta >= Long.SIZE ? 1 : (seen << delta) | 1;
            high = sequence;
        } else {
            // Frames older than the window or already seen are replays.
            if (delta <= -Long.SIZE || (seen & (1L << -delta)) != 0) return false;
            seen |= 1L << -delta;
        }
        locals |= 1 << local;
        latest[local] = sequence;
        return true;
    }
}
