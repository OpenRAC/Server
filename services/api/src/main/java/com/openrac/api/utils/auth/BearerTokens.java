package com.openrac.api.utils.auth;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.system.constants.AuthConstants;

import java.util.regex.Pattern;

/**
 * Reads the only form of sign-in both kinds of session use.
 */

public final class BearerTokens {
    private static final Pattern pattern = Pattern.compile(AuthConstants.BEARER_PATTERN);

    private BearerTokens() {}

    /**
     * @param authorization The only Authorization header of a request, else empty.
     * @return Its token. Anything else is refused.
     */

    public static String read(String authorization) {
        // Every token has the same length and alphabet.
        if (!pattern.matcher(authorization).matches()) throw ApiException.unauthorized();

        return authorization.substring(AuthConstants.BEARER_PREFIX.length());
    }
}
