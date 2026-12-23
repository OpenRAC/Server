package com.openrac.api.model.request;

import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.ModerationConstants;

/**
 * Why an operator does something, for actions that need nothing else.
 * @param reason The reason, for the audit.
 */

public record ReasonRequest(String reason) {
    /**
     * @param body A decoded body.
     * @return The reason, which must be there.
     */

    public static ReasonRequest parse(RequestBody body) {
        body.requireOnly("reason");
        return new ReasonRequest(body.getText("reason", ModerationConstants.MAX_REASON_LENGTH));
    }

    /**
     * @param body A decoded body.
     * @return The reason, empty when none was given.
     */

    public static ReasonRequest parseOptional(RequestBody body) {
        body.requireOnly("reason");
        return new ReasonRequest(body.getText("reason", "", ModerationConstants.MAX_REASON_LENGTH));
    }
}
