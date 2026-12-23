package com.openrac.api.net.http;

import java.util.Map;

/**
 * The route a request resolved to.
 * @param route The route, never null.
 * @param parameters Its decoded path parameters, in path order.
 */

record RouteMatch(Route route, Map<String, String> parameters) {

    /**
     * @return The record a change is about: the first path parameter, else empty.
     */

    String getTarget() {
        return parameters.values().stream().findFirst().orElse("");
    }
}
