package com.openrac.net.packets;

/**
 * Where a party's match stands, as its host reports it with PARTY STATE. The ordinal is the wire
 * byte, so values are only ever appended.
 */

public enum MatchState {
    STAGING, // Players gather and pick their slots; anyone may join.
    STARTED; // The match runs; newcomers only when the host admits them.

    /**
     * Resolves a match state from its byte.
     * @param id The state byte read from the wire.
     * @return The matching state, or null if the byte is out of range.
     */

    public static MatchState get(int id) {
        MatchState[] all = values();

        // Past either end is no state at all.
        if (id < 0 || id >= all.length) return null;

        return all[id];
    }
}
