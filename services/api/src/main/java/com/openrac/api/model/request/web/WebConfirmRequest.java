package com.openrac.api.model.request.web;

import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.AuthConstants;

/**
 * Confirms a sensitive change.
 * @param password The current password, empty after a launcher sign-in.
 */

public record WebConfirmRequest(String password) {

    /**
     * @param body The decoded body.
     * @return The request, or the caller's error.
     */

    public static WebConfirmRequest parse(RequestBody body) {
        body.requireOnly("password");
        return new WebConfirmRequest(body.getText("password", "", AuthConstants.MAX_PASSWORD_BYTES));
    }
}
