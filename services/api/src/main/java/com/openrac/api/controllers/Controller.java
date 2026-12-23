package com.openrac.api.controllers;

import com.openrac.api.net.http.RouteTable;

/**
 * Owns one resource of the API: it declares the routes and turns requests into service calls.
 */

public interface Controller {
    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    void register(RouteTable routes);
}
