package com.openrac.api.net.http;

/**
 * Slow work a route does before its transaction, such as hashing a password or waiting on the
 * launcher. It must never pin a database connection.
 */

@FunctionalInterface
public interface RoutePreparation {
    /**
     * @param context The request, with the pool instead of a transaction.
     * @return What is left to do inside the transaction.
     */

    RouteHandler prepare(ApiContext context);
}
