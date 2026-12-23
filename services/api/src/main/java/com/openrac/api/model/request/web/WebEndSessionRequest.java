package com.openrac.api.model.request.web;

import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.WebAuthConstants;

/**
 * Ends one session, or all the others.
 * @param id The session to end, or null for every session but the caller's.
 */

public record WebEndSessionRequest(String id) {

    /**
     * @param body The decoded body.
     * @return The request, or the caller's error.
     */

    public static WebEndSessionRequest parse(RequestBody body) {
        body.requireOnly("id");

        // An empty body ends every other session.
        return new WebEndSessionRequest(body.has("id") ? body.getText("id", WebAuthConstants.SESSION_ID_LENGTH) : null);
    }
}
