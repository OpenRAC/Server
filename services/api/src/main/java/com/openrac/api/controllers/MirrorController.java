package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.moderation.MirrorService;

/**
 * The copies of the players' homes on other hubs.
 */

public final class MirrorController implements Controller {
    private final MirrorService mirrors;

    /**
     * @param mirrors Asks the hub about them.
     */

    public MirrorController(MirrorService mirrors) {
        this.mirrors = mirrors;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.GET, "/v1/mirrors", "MIRRORS").requires(Role.Permission.READ).handle(this::handleList));
    }

    /**
     * @param context The request.
     * @return The mirrors.
     */

    private MessageResponse handleList(ApiContext context) {
        return context.getPage().toResponse(mirrors.getMirrors(context.getPage()));
    }
}
