package com.openrac.api.model.request;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.ModerationConstants;

/**
 * A decision about an appeal.
 * @param id The appeal.
 * @param accepted Whether the player is right.
 * @param reason Why, shown to the player.
 */

public record AppealDecisionRequest(String id, boolean accepted, String reason) {
    /**
     * @param body A decoded body.
     * @return The decision.
     */

    public static AppealDecisionRequest parse(RequestBody body) {
        body.requireOnly("id", "accept", "reason");
        // Leaving the decision out must not deny an appeal.
        if (!body.has("accept")) throw ApiException.invalid();

        return new AppealDecisionRequest(body.getText("id", ModerationConstants.ID_LENGTH), body.getFlag("accept", false),
                body.getText("reason", ModerationConstants.MAX_REASON_LENGTH));
    }
}
