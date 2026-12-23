package com.openrac.api.net.http;

import com.openrac.api.model.message.MessageResponse;

/**
 * Answers one route, inside the request's transaction unless the route is open.
 */

@FunctionalInterface
public interface RouteHandler {
    /**
     * @param context The request, its caller, transaction and audit row.
     * @return The answer, before the personal data policy.
     */

    MessageResponse handle(ApiContext context);
}
