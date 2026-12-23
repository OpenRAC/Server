package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.StreamResponse;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.network.OverviewService;
import com.openrac.api.service.network.SessionService;

import java.util.Set;

/**
 * What is going on right now, once or as a stream.
 */

public final class LiveController implements Controller {
    private static final String CHAT = "chat";
    private static final Set<String> choices = Set.of("true", "false");

    private final OverviewService overview;
    private final SessionService sessions;

    /**
     * @param overview Sums the network up.
     * @param sessions Knows who is playing.
     */

    public LiveController(OverviewService overview, SessionService sessions) {
        this.overview = overview;
        this.sessions = sessions;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.GET, "/v1/overview", "OVERVIEW").handle(this::handleOverview));
        routes.add(Route.staff(HttpMethod.GET, "/v1/sessions/live", "SESSIONS").handle(this::handleSessions));
        routes.add(Route.staff(HttpMethod.GET, "/v1/events/stream", "STREAM").filters(CHAT).passive().handle(this::handleStream));
    }

    /**
     * @param context The request.
     * @return The network at a glance.
     */

    private MessageResponse handleOverview(ApiContext context) {
        return overview.getOverview(context.getSql());
    }

    /**
     * @param context The request.
     * @return Everyone online.
     */

    private MessageResponse handleSessions(ApiContext context) {
        return context.getPage().cut(sessions.getSessions());
    }

    /**
     * @param context The request.
     * @return Leave to keep the connection open.
     */

    private MessageResponse handleStream(ApiContext context) {
        boolean chat = Boolean.parseBoolean(context.getFilters().getChoice(CHAT, choices));
        // Reading along needs more than looking at numbers.
        if (chat) context.getStaff().role().require(Role.Permission.LIVE_CHAT);

        return new StreamResponse(true, chat);
    }
}
