package com.openrac.api.model.request;

import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.AuthConstants;

/**
 * The second step of a staff sign-in.
 * @param challenge What the first step answered.
 * @param code The authenticator's code, or a recovery code.
 */

public record SignInCodeRequest(String challenge, String code) {
    /**
     * @param body A decoded body.
     * @return The challenge and code.
     */

    public static SignInCodeRequest parse(RequestBody body) {
        body.requireOnly("challenge", "code");
        return new SignInCodeRequest(body.getText("challenge", AuthConstants.MAX_CHALLENGE_LENGTH), body.getText("code", AuthConstants.MAX_CODE_LENGTH));
    }
}
