package com.openrac.api.net.http;

import com.openrac.api.model.auth.WebSession;

/**
 * Resolves the website's callers for the router.
 */

public interface WebsiteAuthenticator {
    /**
     * Refuses absent, repeated and foreign origins.
     * @param request A decoded request.
     */

    void checkOrigin(ApiRequest request);

    /**
     * @param context A request with a bearer, and its transaction or the pool.
     * @return The player behind it.
     */

    WebSession authenticate(ApiContext context);
}
