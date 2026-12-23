package com.openrac.api.model.telemetry;

import com.openrac.api.net.http.ApiException;

/**
 * What staff make of a player's claim that another one cheats.
 */

public enum Verdict {
    CONFIRMED, FALSE, INCONCLUSIVE;

    public static final String PENDING = "PENDING"; // Nobody looked at the claim yet.
    public static final String OBSERVED = "OBSERVED"; // The event claims nothing, so nobody has to.

    /**
     * @param name A verdict as requests spell it.
     * @return The verdict.
     */

    public static Verdict parse(String name) {
        for (Verdict verdict : values()) if (verdict.name().equals(name)) return verdict;

        throw ApiException.invalid();
    }
}
