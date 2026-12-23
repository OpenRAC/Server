package com.openrac.hub.social;

import com.openrac.common.net.packets.model.social.MirrorSummary;
import com.openrac.common.utils.auth.PlayerKeys;

import java.time.Instant;

/**
 * One mirror's outcomes since the hub started, next to the stored queue.
 */

final class MirrorHealth {
    private String attempt;
    private String success;
    private int failures;

    /**
     * @param delivered Whether the mirror acknowledged the revision.
     */

    void record(boolean delivered) {
        attempt = Instant.now().toString();

        // A successful retry clears only this mirror's failure streak.
        if (delivered) {
            failures = 0;
            success = attempt;
        } else failures++;
    }

    /**
     * @param target The mirror's address, which operators see only as a hash.
     * @param enabled Whether the operator still lists the mirror.
     * @param pending How many homes it is behind on.
     * @return The operator's summary.
     */

    MirrorSummary createSummary(String target, boolean enabled, int pending) {
        return new MirrorSummary(PlayerKeys.hash(target), getState(enabled, pending), pending, attempt, success, failures);
    }

    /**
     * @param enabled Whether the operator still lists the mirror.
     * @param pending How many homes it is behind on.
     * @return The state as the API spells it.
     */

    private String getState(boolean enabled, int pending) {
        // A retired mirror may still owe deletion acknowledgements.
        if (!enabled) return "DISABLED";

        // The last attempt went wrong.
        if (failures > 0) return "FAILING";

        // Nothing failed, but it is not up to date.
        if (pending > 0) return "PENDING";

        return success == null ? "UNKNOWN" : "HEALTHY";
    }
}
