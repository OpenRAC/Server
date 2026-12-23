package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.request.MuteRequest;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.moderation.MuteService;

/**
 * Mutes staff hand out.
 */

public final class MuteController implements Controller {
    private final MuteService mutes;
    private final ChangeNotifier notifier;

    /**
     * @param mutes Issues them.
     * @param notifier Tells the servers and dashboards.
     */

    public MuteController(MuteService mutes, ChangeNotifier notifier) {
        this.mutes = mutes;
        this.notifier = notifier;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.POST, "/v1/players/{player}/mute", "MUTE").requires(Role.Permission.MUTE).regional()
                .then(notifier::distribute, notifier::announce).handle(this::handleIssue));
    }

    /**
     * @param context The request.
     * @return The mute.
     */

    private MessageResponse handleIssue(ApiContext context) {
        MuteRequest request = MuteRequest.parse(context.getBody());
        context.getAudit().setReason(request.reason());
        return mutes.issue(context.getSql(), context.getStaff(), context.getRequest().getId("player"), request);
    }
}
