package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.request.AnalyticsQuery;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.history.AnalyticsService;

/**
 * Charts over time.
 */

public final class AnalyticsController implements Controller {
    private final AnalyticsService analytics;

    /**
     * @param analytics Reads the metrics.
     */

    public AnalyticsController(AnalyticsService analytics) {
        this.analytics = analytics;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.GET, "/v1/analytics/{metric}", "ANALYTICS").filters("from", "to", "bucket", "group").handle(this::handleShow));
    }

    /**
     * @param context The request.
     * @return One metric's points in order.
     */

    private MessageResponse handleShow(ApiContext context) {
        AnalyticsQuery query = AnalyticsQuery.parse(context.getRequest().getParameter("metric"), context.getFilters());
        return context.getPage().toResponse(analytics.getPoints(context.getSql(), query, context.getPage()));
    }
}
