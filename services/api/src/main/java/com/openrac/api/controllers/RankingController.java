package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.history.RankingService;
import com.openrac.api.utils.FilterUtils;

/**
 * The ladder of signed results.
 */

public final class RankingController implements Controller {
    private final RankingService rankings;

    /**
     * @param rankings Knows every place.
     */

    public RankingController(RankingService rankings) {
        this.rankings = rankings;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.GET, "/v1/verified-rankings/{account}", "VERIFIED_RANKING").requires(Role.Permission.READ).filters("game").handle(this::handleShow));
    }

    /**
     * @param context The request.
     * @return One player's place.
     */

    private MessageResponse handleShow(ApiContext context) {
        return rankings.getRanking(context.getSql(), context.getRequest().getId("account"), FilterUtils.readGame(context.getFilters()));
    }
}
