package com.openrac.api.model.request.web;

import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.AuthConstants;
import com.openrac.api.system.constants.WebAuthConstants;
import com.openrac.common.system.constants.AccountConstants;

/**
 * Replaces a forgotten password.
 * @param name The account name, in any case.
 * @param code An unused recovery code.
 * @param newPassword The player's choice, not yet checked.
 */

public record WebResetRequest(String name, String code, String newPassword) {

    /**
     * @param body The decoded body.
     * @return The request, or the caller's error.
     */

    public static WebResetRequest parse(RequestBody body) {
        body.requireOnly("name", "code", "newPassword");
        return new WebResetRequest(body.getText("name", AccountConstants.MAX_ACCOUNT_NAME_LENGTH), body.getText("code", WebAuthConstants.MAX_SECRET_LENGTH),
                body.getText("newPassword", "", AuthConstants.MAX_PASSWORD_BYTES));
    }
}
