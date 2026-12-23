package com.openrac.api.model.request.web;

import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.AuthConstants;

/**
 * Sets or changes the password of the signed-in account.
 * @param oldPassword The current password, empty after a launcher sign-in.
 * @param newPassword The player's choice, not yet checked.
 */

public record WebPasswordRequest(String oldPassword, String newPassword) {

    /**
     * @param body The decoded body.
     * @return The request, or the caller's error.
     */

    public static WebPasswordRequest parse(RequestBody body) {
        body.requireOnly("oldPassword", "newPassword");
        return new WebPasswordRequest(body.getText("oldPassword", "", AuthConstants.MAX_PASSWORD_BYTES),
                body.getText("newPassword", "", AuthConstants.MAX_PASSWORD_BYTES));
    }
}
