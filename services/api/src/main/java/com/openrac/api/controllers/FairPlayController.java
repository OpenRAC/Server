package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.request.FlagQuery;
import com.openrac.api.model.request.VerdictRequest;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.history.FairPlayService;
import com.openrac.api.service.network.EventService;
import com.openrac.common.net.packets.model.events.EventKind;

import java.util.Set;

/**
 * What the fair play checks found.
 */

public final class FairPlayController implements Controller {
    private static final Set<String> incidents = Set.of(EventKind.REFUSAL.name(), EventKind.MOD_REFUSAL.name(), EventKind.INTEGRITY.name(),
            EventKind.SUSPICIOUS.name());

    private final EventService events;
    private final FairPlayService flags;
    private final ChangeNotifier notifier;

    /**
     * @param events Finds refusals and suspicions.
     * @param flags Finds and judges the flags.
     * @param notifier Tells the dashboards.
     */

    public FairPlayController(EventService events, FairPlayService flags, ChangeNotifier notifier) {
        this.events = events;
        this.flags = flags;
        this.notifier = notifier;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.GET, "/v1/fairplay/events", "FAIRPLAY").filters("type", "from").handle(this::handleEvents));
        routes.add(Route.staff(HttpMethod.GET, "/v1/fairplay/flags", "FAIRPLAY_FLAGS").filters("source", "from", "server").handle(this::handleFlags));
        routes.add(Route.staff(HttpMethod.GET, "/v1/fairplay/flags/{flag:number}/evidence", "FAIRPLAY_EVIDENCE").handle(this::handleEvidence));
        routes.add(Route.staff(HttpMethod.POST, "/v1/fairplay/flags/{flag:number}/review", "FAIRPLAY_REVIEW").requires(Role.Permission.FAIRPLAY_REVIEW)
                .then(notifier::announce).handle(this::handleReview));
    }

    /**
     * @param context The request.
     * @return Refusals, failed integrity rounds and suspicions.
     */

    private MessageResponse handleEvents(ApiContext context) {
        String type = context.getFilters().getChoice("type", incidents);
        long since = context.getFilters().getTime("from", 0);
        return context.getPage().toResponse(events.getIncidents(context.getSql(), type, since, context.getPage()));
    }

    /**
     * @param context The request.
     * @return The flags that match.
     */

    private MessageResponse handleFlags(ApiContext context) {
        return context.getPage().toResponse(flags.getFlags(context.getSql(), FlagQuery.parse(context.getFilters()), context.getPage()));
    }

    /**
     * @param context The request.
     * @return Everything staff need to judge one flag.
     */

    private MessageResponse handleEvidence(ApiContext context) {
        return flags.getEvidence(context.getSql(), context.getRequest().getId("flag"));
    }

    /**
     * @param context The request.
     * @return The claim's new state.
     */

    private MessageResponse handleReview(ApiContext context) {
        VerdictRequest request = VerdictRequest.parse(context.getBody());
        context.getAudit().setReason(request.reason());
        return flags.review(context.getSql(), context.getStaff(), context.getRequest().getId("flag"), request.verdict());
    }
}
