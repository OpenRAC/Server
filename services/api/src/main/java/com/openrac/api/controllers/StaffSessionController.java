package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.SuccessResponse;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.staff.StaffSessionService;

/**
 * The operator's own session.
 */

public final class StaffSessionController implements Controller {
    private final StaffSessionService sessions;
    private final ChangeNotifier notifier;

    /**
     * @param sessions Knows the live sessions.
     * @param notifier Closes the dashboards of an ended one.
     */

    public StaffSessionController(StaffSessionService sessions, ChangeNotifier notifier) {
        this.sessions = sessions;
        this.notifier = notifier;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.GET, "/v1/auth/me", "ME").handle(this::handleDescribe));
        routes.add(Route.staff(HttpMethod.POST, "/v1/auth/logout", "LOGOUT").regional().then(notifier::recheckSessions).handle(this::handleLogout));
    }

    /**
     * @param context The request.
     * @return Who is signed in, and what the role allows.
     */

    private MessageResponse handleDescribe(ApiContext context) {
        return sessions.describe(context.getSql(), context.getStaff());
    }

    /**
     * @param context The request.
     * @return A confirmation.
     */

    private MessageResponse handleLogout(ApiContext context) {
        context.getBody().requireOnly();
        sessions.end(context.getSql(), context.getStaff());
        return new SuccessResponse();
    }
}
