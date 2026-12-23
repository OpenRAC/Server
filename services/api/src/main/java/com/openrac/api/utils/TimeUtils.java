package com.openrac.api.utils;

import java.time.Instant;

/**
 * Times as the contract spells them.
 */

public final class TimeUtils {
    private TimeUtils() {}

    /**
     * @param millis Milliseconds since 1970.
     * @return The same time in ISO 8601, in UTC.
     */

    public static String toIso(long millis) {
        return Instant.ofEpochMilli(millis).toString();
    }

    /**
     * @param millis Milliseconds since 1970, or zero for never.
     * @return The same time in ISO 8601, or null so the answer omits it.
     */

    public static String toOptionalIso(long millis) {
        return millis == 0 ? null : toIso(millis);
    }
}
