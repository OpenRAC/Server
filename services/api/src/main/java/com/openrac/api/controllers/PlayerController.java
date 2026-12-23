package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.history.PlayerService;
import com.openrac.api.service.history.ProfileService;

/**
 * The players, for whoever may read.
 */

public final class PlayerController implements Controller {
    private final PlayerService players;
    private final ProfileService profiles;

    /**
     * @param players Finds players.
     * @param profiles Gathers what is known about one.
     */

    public PlayerController(PlayerService players, ProfileService profiles) {
        this.players = players;
        this.profiles = profiles;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.GET, "/v1/players", "PLAYERS").filters("q").handle(this::handleSearch));
        routes.add(Route.staff(HttpMethod.GET, "/v1/players/{player}", "PLAYER").handle(this::handleShow));
    }

    /**
     * @param context The request.
     * @return The players a search finds.
     */

    private MessageResponse handleSearch(ApiContext context) {
        return players.search(context.getSql(), context.getFilters().get("q"), context.getPage());
    }

    /**
     * @param context The request.
     * @return Everything staff may know about one player.
     */

    private MessageResponse handleShow(ApiContext context) {
        return profiles.getProfile(context.getSql(), context.getRequest().getId("player"));
    }
}
