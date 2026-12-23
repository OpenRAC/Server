package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.SuccessResponse;
import com.openrac.api.model.message.moderation.BanResponse;
import com.openrac.api.model.request.BanRequest;
import com.openrac.api.model.request.ReasonRequest;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.moderation.BanService;

/**
 * Bans staff hand out and lift.
 */

public final class BanController implements Controller {
    private final BanService bans;
    private final ChangeNotifier notifier;

    /**
     * @param bans Issues and lifts them.
     * @param notifier Tells the servers and dashboards.
     */

    public BanController(BanService bans, ChangeNotifier notifier) {
        this.bans = bans;
        this.notifier = notifier;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.GET, "/v1/bans", "BANS").handle(this::handleList));
        routes.add(Route.staff(HttpMethod.POST, "/v1/bans", "BAN").requires(Role.Permission.BAN).regional().then(notifier::distribute, notifier::announce)
                .handle(this::handleIssue));
        routes.add(Route.staff(HttpMethod.DELETE, "/v1/bans/{ban}", "UNBAN").requires(Role.Permission.BAN).regional()
                .then(notifier::distribute, notifier::announce).handle(this::handleRevoke));
    }

    /**
     * @param context The request.
     * @return Every ban.
     */

    private MessageResponse handleList(ApiContext context) {
        return context.getPage().toResponse(bans.getBans(context.getSql(), context.getPage()));
    }

    /**
     * @param context The request.
     * @return The ban.
     */

    private MessageResponse handleIssue(ApiContext context) {
        BanRequest request = BanRequest.parse(context.getBody());
        context.getAudit().setReason(request.reason());
        BanResponse ban = bans.issue(context.getSql(), context.getStaff(), request);
        // The audit outlives an address, so it names the ban.
        context.getAudit().setTarget(request.target().isPersonal() ? ban.id() : ban.value());
        return ban;
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleRevoke(ApiContext context) {
        context.getAudit().setReason(ReasonRequest.parse(context.getBody()).reason());
        bans.revoke(context.getSql(), context.getStaff(), context.getRequest().getParameter("ban"));
        return new SuccessResponse();
    }
}
