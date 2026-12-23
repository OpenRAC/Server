package com.openrac.api.model.request;

import com.openrac.api.model.telemetry.Verdict;
import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.ModerationConstants;
import com.openrac.api.system.constants.TelemetryConstants;

/**
 * A verdict about a fair play claim. It never sanctions anyone.
 * @param verdict What the evidence shows.
 * @param reason Why, for the audit.
 */

public record VerdictRequest(Verdict verdict, String reason) {
    /**
     * @param body A decoded body.
     * @return The verdict.
     */

    public static VerdictRequest parse(RequestBody body) {
        body.requireOnly("verdict", "reason");
        String verdict = body.getText("verdict", TelemetryConstants.MAX_VERDICT_LENGTH);
        return new VerdictRequest(Verdict.parse(verdict), body.getText("reason", ModerationConstants.MAX_REASON_LENGTH));
    }
}
