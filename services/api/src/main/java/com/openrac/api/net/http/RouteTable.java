package com.openrac.api.net.http;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.system.constants.HttpConstants;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Every operation of the API. Controllers add theirs at startup, and nothing changes after that.
 */

public final class RouteTable {
    private final List<Route> routes = new ArrayList<>();
    private final Set<String> shapes = new HashSet<>();

    /**
     * @param route A finished route.
     */

    public void add(Route route) {
        // Two controllers must never claim one operation.
        if (!shapes.add(route.getMethod() + " " + route.getShape()))
            throw new IllegalStateException("Duplicate route: " + route.getMethod() + " " + route.getShape() + ".");

        routes.add(route);
    }

    /**
     * Finds what a request is for. An unknown path still authenticates, so it never says what exists.
     * @param method The verb.
     * @param path The raw path.
     * @return The route and its parameters, or a stand-in when no controller claims the path.
     */

    RouteMatch resolve(String method, String path) {
        String[] segments = PathTemplate.split(path);
        boolean versioned = path.matches(HttpConstants.PATH_PATTERN);
        for (Route route : routes) {
            Map<String, String> parameters = route.getPath().match(segments);
            // Another path entirely.
            if (parameters == null) continue;
            if (route.getMethod().name().equals(method)) return new RouteMatch(route, parameters);

            // A free-form segment keeps the path valid under any method.
            versioned |= route.getPath().isFreeForm();
        }
        // Malformed paths fail before anyone signs in.
        if (!versioned) throw ApiException.missing();

        return new RouteMatch(Route.unknown(HttpMethod.valueOf(method), findAccess(method, path)), Map.of());
    }

    /**
     * @param method The verb.
     * @param path A raw path no controller claims.
     * @return The session its caller needs before hearing that it does not exist.
     */

    private Access findAccess(String method, String path) {
        // The path alone tells which session its caller holds.
        if (!path.startsWith(HttpConstants.WEBSITE_PREFIX)) return Access.STAFF;

        String[] segments = PathTemplate.split(path);
        boolean open = routes.stream().filter(route -> route.getAccess() == Access.WEBSITE_VISITOR && route.getMethod().name().equals(method))
                .anyMatch(route -> route.getPath().sharesCollection(segments));

        // Anyone may browse a public collection, missing pages included.
        return open ? Access.WEBSITE_VISITOR : Access.WEBSITE_PLAYER;
    }

    /**
     * @return Every route, in the order controllers declared them.
     */

    public List<Route> getRoutes() {
        return List.copyOf(routes);
    }
}
