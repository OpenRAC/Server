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

    boolean accept(int sequence, int local) {
        // Never replace newer movement in a legacy TCP outbox.
        if ((locals & (1 << local)) != 0 && sequence - latest[local] <= 0) return false;

        int delta = sequence - high;
        if (seen == 0 || delta > 0) {
            seen = seen == 0 || delta >= Long.SIZE ? 1 : (seen << delta) | 1;
            high = sequence;
        } else {
            if (delta <= -Long.SIZE || (seen & (1L << -delta)) != 0) return false;
            seen |= 1L << -delta;
        }
        locals |= 1 << local;
        latest[local] = sequence;
        return true;
    }
}
