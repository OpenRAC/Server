package com.openrac.api.model.request;

import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.ModerationConstants;

/**
 * Stops a player's request for a new key.
 * @param revision The request as the operator saw it.
 * @param reason Why, for the audit.
 */

public record RecoveryCancelRequest(long revision, String reason) {
    /**
     * @param body A decoded body.
     * @return The cancellation.
     */

    public static RecoveryCancelRequest parse(RequestBody body) {
        body.requireOnly("revision", "reason");
        return new RecoveryCancelRequest(body.getNumericId("revision"), body.getText("reason", ModerationConstants.MAX_REASON_LENGTH));
    }
}
