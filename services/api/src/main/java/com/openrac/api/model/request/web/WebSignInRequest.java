package com.openrac.api.model.request.web;

import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.AuthConstants;
import com.openrac.common.system.constants.AccountConstants;

/**
 * Signs in with a password.
 * @param name The account name, in any case.
 * @param password The submitted password, or empty.
 */

public record WebSignInRequest(String name, String password) {

    /**
     * @param body The decoded body.
     * @return The request, or the caller's error.
     */

    public static WebSignInRequest parse(RequestBody body) {
        body.requireOnly("name", "password");
        return new WebSignInRequest(body.getText("name", AccountConstants.MAX_ACCOUNT_NAME_LENGTH),
                body.getText("password", "", AuthConstants.MAX_PASSWORD_BYTES));
    }
}
