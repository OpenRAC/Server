package com.openrac.hub.directory;

import com.openrac.hub.model.Refusal;
import com.openrac.hub.system.constants.DirectoryConstants;

/**
 * Journaled delay for a verified backup or friend quorum. The verifier must persist the returned
 * state and notify every linked device. No network request may nominate a replacement directly.
 * @param candidate The waiting device, or empty.
 * @param ready When it may replace the others.
 * @param blocked Until when a veto keeps new requests out.
 */

public record RecoveryWait(String candidate, long ready, long blocked) {
    public static final RecoveryWait empty = new RecoveryWait("", 0, 0);

    /**
     * @param candidate New device authorized by a weaker recovery method.
     * @param now Current epoch second.
     * @return The single pending request.
     */

    public RecoveryWait begin(String candidate, long now) {
        Refusal.WAIT.unless(!isPending() && !candidate.isEmpty() && now >= blocked);

        return new RecoveryWait(candidate, Math.addExact(now, DirectoryConstants.RECOVERY_WAIT_SECONDS), 0);
    }

    /**
     * @param now Current epoch second at the signed veto.
     * @return A week of protection against repeated requests.
     */

    public RecoveryWait cancel(long now) {
        Refusal.MISSING.unless(isPending());

        return new RecoveryWait("", 0, Math.addExact(now, DirectoryConstants.RECOVERY_BLOCK_SECONDS));
    }

    /**
     * @param now Current epoch second.
     * @return The approved replacement only once the veto period ends.
     */

    public String finish(long now) {
        Refusal.WAIT.unless(isPending() && now >= ready);

        return candidate;
    }

    /**
     * @return Whether a device is waiting to replace the others.
     */

    public boolean isPending() {
        return !candidate.isEmpty();
    }
}
