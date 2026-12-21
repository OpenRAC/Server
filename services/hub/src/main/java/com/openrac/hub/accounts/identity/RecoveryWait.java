package com.openrac.hub.accounts.identity;

import java.time.Duration;

/**
 * Journaled delay for a verified backup or friend quorum.
 * The verifier must persist the returned state and notify every linked device.
 * No network request may nominate a replacement directly.
 */

public record RecoveryWait(String candidate, long ready, long blocked) {
    public static final long BLOCK_SECONDS = 7L * 86400;
    public static final RecoveryWait empty = new RecoveryWait("", 0, 0);

    /**
     * @param candidate New device authorized by a weaker recovery method.
     * @param now Current epoch second.
     * @return The single pending request.
     */

    public RecoveryWait begin(String candidate, long now) {
        Change.require(this.candidate.isEmpty() && !candidate.isEmpty() && now >= blocked, "wait");

        return new RecoveryWait(candidate, Math.addExact(now, Duration.ofHours(72).toSeconds()), 0);
    }

    /**
     * @param now Current epoch second at the signed veto.
     * @return A week of protection against repeated requests.
     */

    public RecoveryWait cancel(long now) {
        Change.require(!candidate.isEmpty(), "missing");

        return new RecoveryWait("", 0, Math.addExact(now, BLOCK_SECONDS));
    }

    /**
     * @param now Current epoch second.
     * @return The approved replacement only once the veto period ends.
     */

    public String finish(long now) {
        Change.require(!candidate.isEmpty() && now >= ready, "wait");

        return candidate;
    }
}
