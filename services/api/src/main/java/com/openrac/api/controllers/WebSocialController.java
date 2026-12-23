package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.SuccessResponse;
import com.openrac.api.model.request.web.WebFriendRequest;
import com.openrac.api.net.http.Access;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.web.WebServiceRegistry;
import com.openrac.api.service.web.WebViewer;
import com.openrac.common.net.packets.model.web.WebOperation;

/**
 * The signed-in player's friends, blocks and clan.
 */

public final class WebSocialController implements Controller {
    private final WebServiceRegistry services;

    /**
     * @param services The website's services.
     */

    public WebSocialController(WebServiceRegistry services) {
        this.services = services;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.of(HttpMethod.GET, "/v1/web/me/friends", Access.WEBSITE_PLAYER, "WEB_FRIENDS").handle(this::handleFriends));
        routes.add(Route.of(HttpMethod.POST, "/v1/web/me/friends", Access.WEBSITE_PLAYER, "WEB_INVITE").handle(this::handleInvite));
        routes.add(Route.of(HttpMethod.PUT, "/v1/web/me/friends/{account}", Access.WEBSITE_PLAYER, "WEB_ACCEPT").handle(this::handleAccept));
        routes.add(Route.of(HttpMethod.DELETE, "/v1/web/me/friends/{account}", Access.WEBSITE_PLAYER, "WEB_REMOVE").handle(this::handleRemove));
        routes.add(Route.of(HttpMethod.GET, "/v1/web/me/blocks", Access.WEBSITE_PLAYER, "WEB_BLOCKS").handle(this::handleBlocks));
        routes.add(Route.of(HttpMethod.DELETE, "/v1/web/me/blocks/{account}", Access.WEBSITE_PLAYER, "WEB_UNBLOCK").handle(this::handleUnblock));
        routes.add(Route.of(HttpMethod.GET, "/v1/web/me/clan", Access.WEBSITE_PLAYER, "WEB_MEMBERSHIP").handle(this::handleMembership));
        routes.add(Route.of(HttpMethod.DELETE, "/v1/web/me/clan", Access.WEBSITE_PLAYER, "WEB_LEAVE").handle(this::handleLeave));
    }

    /**
     * @param context The request.
     * @return The player's friends and requests.
     */

    private MessageResponse handleFriends(ApiContext context) {
        return context.getPage().cut(services.getSocial().getFriends(open(context)));
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleInvite(ApiContext context) {
        WebFriendRequest body = WebFriendRequest.parse(context.getBody());
        WebViewer viewer = open(context);
        return change(context, viewer, WebOperation.INVITE, services.getSocial().findAccount(viewer, body.name()));
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleAccept(ApiContext context) {
        return changePeer(context, WebOperation.ACCEPT);
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleRemove(ApiContext context) {
        return changePeer(context, WebOperation.REMOVE);
    }

    /**
     * @param context The request.
     * @return The players the player blocked.
     */

    private MessageResponse handleBlocks(ApiContext context) {
        return context.getPage().cut(services.getSocial().getBlocks(open(context)));
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleUnblock(ApiContext context) {
        return changePeer(context, WebOperation.UNBLOCK);
    }

    /**
     * @param context The request.
     * @return The player's clan, if any.
     */

    private MessageResponse handleMembership(ApiContext context) {
        return services.getSocial().getMembership(open(context));
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleLeave(ApiContext context) {
        context.getBody().requireOnly();
        // Leaving a clan concerns no other account.
        return change(context, open(context), WebOperation.LEAVE, 0);
    }

    /**
     * Changes the relationship with the account in the path.
     * @param context The request.
     * @param operation What to do.
     * @return A confirmation.
     */

    private MessageResponse changePeer(ApiContext context, WebOperation operation) {
        context.getBody().requireOnly();
        return change(context, open(context), operation, context.getRequest().getId("account"));
    }

    /**
     * @param context The request.
     * @param viewer Its player.
     * @param operation What to do.
     * @param peerId The other account, or 0.
     * @return A confirmation.
     */

    private MessageResponse change(ApiContext context, WebViewer viewer, WebOperation operation, long peerId) {
        context.getAudit().setTarget(Long.toString(peerId));
        services.getSocial().change(viewer, operation, peerId);
        return new SuccessResponse();
    }

    /**
     * @param context The request.
     * @return What its player may read.
     */

    private WebViewer open(ApiContext context) {
        return services.getViewers().open(context.getSql(), context.getWebSession());
    }
}
