package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.request.MatchQuery;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.PageRequest;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.history.MatchService;

/**
 * Finished matches.
 */

public final class MatchController implements Controller {
    private final MatchService matches;

    /**
     * @param matches Finds them.
     */

    public MatchController(MatchService matches) {
        this.matches = matches;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.GET, "/v1/matches", "MATCHES").filters("game", "map", "mode", "from", "to").handle(this::handleList));
        routes.add(Route.staff(HttpMethod.GET, "/v1/matches/{match}", "MATCH").handle(this::handleShow));
    }

    /**
     * @param context The request.
     * @return The matches that fit, the latest first.
     */

    private MessageResponse handleList(ApiContext context) {
        MatchQuery query = MatchQuery.parse(context.getFilters());
        PageRequest page = query.page();
        // Two histories are merged, so each must reach the page's end.
        return page.cut(matches.getMatches(context.getSql(), query.filter(), page.offset() + page.getProbe()));
    }

    /**
     * @param context The request.
     * @return One match.
     */

    private MessageResponse handleShow(ApiContext context) {
        return matches.getMatch(context.getSql(), context.getRequest().getParameter("match"));
    }
}
