package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.SuccessResponse;
import com.openrac.api.model.request.ClanModerationRequest;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.moderation.ClanService;

/**
 * Clans, for moderation.
 */

public final class ClanController implements Controller {
    private static final String ACTION_PREFIX = "CLAN_";

    private final ClanService clans;
    private final ChangeNotifier notifier;

    /**
     * @param clans Asks the hub about them.
     * @param notifier Tells the dashboards.
     */

    public ClanController(ClanService clans, ChangeNotifier notifier) {
        this.clans = clans;
        this.notifier = notifier;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.GET, "/v1/clans", "CLANS").requires(Role.Permission.READ).handle(this::handleList));
        routes.add(Route.staff(HttpMethod.GET, "/v1/clans/{clan}", "CLAN").requires(Role.Permission.READ).handle(this::handleShow));
        routes.add(Route.staff(HttpMethod.POST, "/v1/clans/{clan}/moderate", "MODERATE_CLAN").requires(Role.Permission.MODERATE_CLANS)
                .then(notifier::announce).handle(this::handleModerate));
    }

    /**
     * @param context The request.
     * @return The clans.
     */

    private MessageResponse handleList(ApiContext context) {
        return context.getPage().toResponse(clans.getClans(context.getPage()));
    }

    /**
     * @param context The request.
     * @return One clan.
     */

    private MessageResponse handleShow(ApiContext context) {
        return clans.getClan(context.getRequest().getId("clan"));
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleModerate(ApiContext context) {
        long clan = context.getRequest().getId("clan");
        ClanModerationRequest request = ClanModerationRequest.parse(context.getBody());
        context.getAudit().setAction(ACTION_PREFIX + request.operation());
        context.getAudit().setReason(request.reason());
        if (request.member() != 0) context.getAudit().setTarget(clan + "/" + request.member());

        clans.moderate(context.getSql(), context.getStaff(), clan, request);
        return new SuccessResponse();
    }
}
