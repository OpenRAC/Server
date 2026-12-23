package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.utils.GameNames;

/**
 * The names of games, discs, maps and modes.
 */

public final class CatalogController implements Controller {
    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.GET, "/v1/catalog", "CATALOG").handle(context -> GameNames.getCatalog()));
    }
}
