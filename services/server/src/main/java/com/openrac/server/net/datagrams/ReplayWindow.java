package com.openrac.server.net.datagrams;

/**
 * Takes each packet number once, in any order within the last sixty-four. It only advances after
 * the packet proved authentic, so a forgery cannot push real packets out of it.
 */

final class ReplayWindow {
    private long highest;
    private long seen; // One bit per number, the highest in bit 0.

    /**
     * Records a sequence number if it is new and inside the window.
     * @param sequence The sequence number to check.
     * @return True when the sequence was not seen before.
     */

    boolean accept(long sequence) {
        // Sequence zero is never valid.
        if (sequence <= 0) return false;

        // A newer sequence slides the window forward.
        if (sequence > highest) {
            long shift = sequence - highest;

            // A jump past the window width clears all history.
            seen = shift >= Long.SIZE ? 1 : (seen << shift) | 1;
            highest = sequence;
            return true;
        }

        long age = highest - sequence;

        // Too old or already seen sequences are rejected.
        if (age >= Long.SIZE || (seen & (1L << age)) != 0) return false;

        seen |= 1L << age;
        return true;
    }

    /**
     * @return The newest sequence accepted.
     */

    long getHighest() {
        return highest;
    }
}
