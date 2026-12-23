package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.web.WebDeletionResponse;
import com.openrac.api.model.message.web.WebRenameResponse;
import com.openrac.api.model.request.web.WebAppealRequest;
import com.openrac.api.model.request.web.WebConfirmRequest;
import com.openrac.api.model.request.web.WebPrivacyRequest;
import com.openrac.api.model.request.web.WebRenameRequest;
import com.openrac.api.net.http.Access;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteHandler;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.web.WebServiceRegistry;
import com.openrac.api.service.web.WebViewer;
import com.openrac.common.database.Sql;

import java.util.function.Function;

/**
 * The signed-in player's own account: settings, name, sanctions, export and deletion.
 */

public final class WebAccountController implements Controller {
    private final WebServiceRegistry services;

    /**
     * @param services The website's services.
     */

    public WebAccountController(WebServiceRegistry services) {
        this.services = services;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.of(HttpMethod.GET, "/v1/web/me", Access.WEBSITE_PLAYER, "WEB_ACCOUNT").handle(this::handleAccount));
        routes.add(Route.of(HttpMethod.PATCH, "/v1/web/me", Access.WEBSITE_PLAYER, "WEB_PRIVACY").handle(this::handlePrivacy));
        routes.add(Route.of(HttpMethod.DELETE, "/v1/web/me", Access.WEBSITE_PLAYER, "WEB_DELETE").prepare(this::prepareDeletion));
        routes.add(Route.of(HttpMethod.POST, "/v1/web/me/name", Access.WEBSITE_PLAYER, "WEB_RENAME").prepare(this::prepareRename));
        routes.add(Route.of(HttpMethod.GET, "/v1/web/me/devices", Access.WEBSITE_PLAYER, "WEB_DEVICES").handle(this::handleDevices));
        routes.add(Route.of(HttpMethod.GET, "/v1/web/me/sanctions", Access.WEBSITE_PLAYER, "WEB_SANCTIONS").handle(this::handleSanctions));
        routes.add(Route.of(HttpMethod.POST, "/v1/web/me/appeals", Access.WEBSITE_PLAYER, "WEB_APPEAL").handle(this::handleAppeal));
        routes.add(Route.of(HttpMethod.GET, "/v1/web/me/export", Access.WEBSITE_PLAYER, "WEB_EXPORT").handle(this::handleExport));
    }

    /**
     * @param context The request.
     * @return The account and its settings.
     */

    private MessageResponse handleAccount(ApiContext context) {
        return services.getAccounts().getAccount(open(context));
    }

    /**
     * @param context The request.
     * @return The account with its new settings.
     */

    private MessageResponse handlePrivacy(ApiContext context) {
        return services.getAccounts().changePrivacy(open(context), WebPrivacyRequest.parse(context.getBody()));
    }

    /**
     * @param context The request.
     * @return The deletion of a confirmed account.
     */

    private RouteHandler prepareDeletion(ApiContext context) {
        WebConfirmRequest body = WebConfirmRequest.parse(context.getBody());
        Function<Sql, WebDeletionResponse> deletion = services.getIdentities().delete(
                services.getConfirmations().confirm(context.getWebSession(), body.password()));
        return transaction -> deletion.apply(transaction.getSql());
    }

    /**
     * @param context The request.
     * @return The rename, finished in the transaction when the hub has none.
     */

    private RouteHandler prepareRename(ApiContext context) {
        WebRenameRequest body = WebRenameRequest.parse(context.getBody());
        Function<Sql, WebRenameResponse> rename = services.getIdentities().rename(context.getWebSession(), body.name());
        return transaction -> rename.apply(transaction.getSql());
    }

    /**
     * @param context The request.
     * @return The player's approved launchers.
     */

    private MessageResponse handleDevices(ApiContext context) {
        return context.getPage().cut(services.getSocial().getDevices(open(context)));
    }

    /**
     * @param context The request.
     * @return Every ban and mute of the player.
     */

    private MessageResponse handleSanctions(ApiContext context) {
        return context.getPage().cut(services.getSanctions().getSanctions(open(context)));
    }

    /**
     * @param context The request.
     * @return The new appeal's number.
     */

    private MessageResponse handleAppeal(ApiContext context) {
        WebAppealRequest body = WebAppealRequest.parse(context.getBody());
        context.getAudit().setTarget(body.sanction());
        return services.getSanctions().appeal(open(context), body);
    }

    /**
     * @param context The request.
     * @return Everything the website keeps about the player.
     */

    private MessageResponse handleExport(ApiContext context) {
        return services.getExports().export(open(context), context.getWebSession(), context.getRequest().getIp());
    }

    /**
     * @param context The request.
     * @return What its player may read.
     */

    private WebViewer open(ApiContext context) {
        return services.getViewers().open(context.getSql(), context.getWebSession());
    }
}
