package com.openrac.api.net.http;

import com.openrac.api.model.auth.WebSession;
import com.openrac.api.service.web.WebSessionService;
import com.openrac.api.system.constants.WebAuthConstants;
import com.openrac.api.utils.auth.BearerTokens;

/**
 * Resolves the website's callers from their origin and bearer token. No cookie is ever accepted.
 */

public final class WebSessionAuthenticator implements WebsiteAuthenticator {
    private final WebSessionService sessions;

    /**
     * @param sessions Knows the live sessions.
     */

    public WebSessionAuthenticator(WebSessionService sessions) {
        this.sessions = sessions;
    }

    /**
     * Refuses absent, repeated and foreign origins.
     * @param request A decoded request.
     */

    @Override
    public void checkOrigin(ApiRequest request) {
        checkOrigin(request.getOrigin());
    }

    /**
     * @param context A request with a bearer, and its transaction or the pool.
     * @return The player behind it.
     */

    @Override
    public WebSession authenticate(ApiContext context) {
        return sessions.resolve(context.getSql(), BearerTokens.read(context.getRequest().getAuthorization()));
    }

    /**
     * @param submitted The only Origin header of a request, else empty.
     */

    static void checkOrigin(String submitted) {
        String origin = WebAuthConstants.ORIGIN;

        // A disabled site cannot accidentally trust a missing header.
        if (origin.isBlank() || origin.equals("null") || !origin.equals(submitted))
            throw new ApiException(403, "ORIGIN", "Check the website origin.");
    }
}
