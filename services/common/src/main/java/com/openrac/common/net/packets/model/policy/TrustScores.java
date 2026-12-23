package com.openrac.common.net.packets.model.policy;

import com.openrac.common.system.constants.AdminConstants;

import java.util.Map;

/**
 * One short-lived projection for the live accounts on a single registration.
 * @param boot The hub lifetime it was made in.
 * @param expires When it stops counting, in Unix milliseconds.
 * @param values Each account's score, from 0 to 100.
 */

public record TrustScores(String boot, long expires, Map<Long, Integer> values) {
    /**
     * @param account Authenticated account on the region.
     * @param minimum Threshold selected by the region operator.
     * @param now Current UTC milliseconds.
     * @return Whether this snapshot authorizes a trusted seat.
     */

    public boolean permits(long account, int minimum, long now) {
        boolean fresh = expires > now && expires <= now + AdminConstants.SCORE_LIFETIME_MS;

        return account > 0 && minimum > 0 && minimum <= AdminConstants.MAX_SCORE && fresh && values.getOrDefault(account, -1) >= minimum;
    }
}
