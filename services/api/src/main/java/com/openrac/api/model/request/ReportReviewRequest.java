package com.openrac.api.model.request;

import com.openrac.api.model.moderation.ReportDecision;
import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.ModerationConstants;

/**
 * A decision about a player's report. Sanctions are decided separately.
 * @param decision Whether the report was right.
 * @param reason Why, for the audit.
 */

public record ReportReviewRequest(ReportDecision decision, String reason) {
    /**
     * @param body A decoded body.
     * @return The decision.
     */

    public static ReportReviewRequest parse(RequestBody body) {
        body.requireOnly("decision", "reason");
        String reason = body.getText("reason", ModerationConstants.MAX_REASON_LENGTH);
        return new ReportReviewRequest(ReportDecision.parse(body.getText("decision", ModerationConstants.MAX_DECISION_LENGTH)), reason);
    }
}
