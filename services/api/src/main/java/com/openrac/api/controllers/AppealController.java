package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.SuccessResponse;
import com.openrac.api.model.request.AppealDecisionRequest;
import com.openrac.api.model.request.AppealRequest;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.moderation.AppealService;

/**
 * Appeals against bans and mutes.
 */

public final class AppealController implements Controller {
    private final AppealService appeals;
    private final ChangeNotifier notifier;

    /**
     * @param appeals Takes and decides them.
     * @param notifier Tells the servers and dashboards.
     */

    public AppealController(AppealService appeals, ChangeNotifier notifier) {
        this.appeals = appeals;
        this.notifier = notifier;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.GET, "/v1/appeals", "APPEALS").requires(Role.Permission.BAN).handle(this::handleList));
        routes.add(Route.staff(HttpMethod.POST, "/v1/appeals", "APPEAL").requires(Role.Permission.BAN).then(notifier::distribute, notifier::announce)
                .handle(this::handleChange));
    }

    /**
     * @param context The request.
     * @return Every appeal.
     */

    private MessageResponse handleList(ApiContext context) {
        return context.getPage().toResponse(appeals.getAppeals(context.getSql(), context.getPage()));
    }

    /**
     * One path serves both steps of an appeal.
     * @param context The request.
     * @return The new appeal's number, or a confirmation.
     */

    private MessageResponse handleChange(ApiContext context) {
        return AppealRequest.isFiling(context.getBody()) ? file(context) : decide(context);
    }

    /**
     * @param context The request.
     * @return The new appeal's number.
     */

    private MessageResponse file(ApiContext context) {
        AppealRequest request = AppealRequest.parse(context.getBody());
        context.getAudit().setTarget(request.ban());
        return appeals.file(context.getSql(), context.getStaff(), request);
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse decide(ApiContext context) {
        AppealDecisionRequest request = AppealDecisionRequest.parse(context.getBody());
        context.getAudit().setTarget(request.id());
        context.getAudit().setReason(request.reason());
        appeals.decide(context.getSql(), context.getStaff(), request);
        return new SuccessResponse();
    }
}
