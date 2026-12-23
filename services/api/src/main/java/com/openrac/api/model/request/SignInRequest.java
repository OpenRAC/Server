package com.openrac.api.model.request;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.AuthConstants;
import com.openrac.common.system.constants.AccountConstants;
import com.openrac.common.utils.AccountUtils;

/**
 * The first step of a staff sign-in.
 * @param username The account's name.
 * @param password Its password, empty when none was sent.
 */

public record SignInRequest(String username, String password) {
    /**
     * @param body A decoded body.
     * @return The name and password.
     */

    public static SignInRequest parse(RequestBody body) {
        body.requireOnly("username", "password");
        String username = body.getText("username", AccountConstants.MAX_ACCOUNT_NAME_LENGTH);
        // A name no account can have needs no lookup.
        if (!AccountUtils.isValidName(username)) throw ApiException.invalid();

        return new SignInRequest(username, body.getText("password", "", AuthConstants.MAX_PASSWORD_BYTES));
    }
}
