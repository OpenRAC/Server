package com.openrac.api.model.request.web;

import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.WebDirectoryConstants;

/**
 * Appeals a ban or mute.
 * @param sanction The caller's own sanction.
 * @param message The caller's words.
 */

public record WebAppealRequest(String sanction, String message) {

    /**
     * @param body The decoded body.
     * @return The request, or the caller's error.
     */

    public static WebAppealRequest parse(RequestBody body) {
        body.requireOnly("sanction", "message");
        return new WebAppealRequest(body.getText("sanction", WebDirectoryConstants.SANCTION_ID_LENGTH),
                body.getText("message", WebDirectoryConstants.MAX_APPEAL_LENGTH));
    }
}
