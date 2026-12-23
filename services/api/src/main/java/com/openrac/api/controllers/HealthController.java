package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.message.HealthResponse;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.message.TextResponse;
import com.openrac.api.model.message.VersionResponse;
import com.openrac.api.net.http.Access;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.network.HealthService;
import com.openrac.api.service.network.MetricsService;

/**
 * What load balancers and scrapers ask before anyone signs in.
 */

public final class HealthController implements Controller {
    private static final String VERSION = "1.0.0";
    private static final String CONTRACT = "v1";
    private static final String METRICS_TYPE = "text/plain; version=0.0.4; charset=utf-8";

    private final HealthService health;
    private final MetricsService metrics;

    /**
     * @param health Knows what the service depends on.
     * @param metrics Counts for a scraper.
     */

    public HealthController(HealthService health, MetricsService metrics) {
        this.health = health;
        this.metrics = metrics;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.of(HttpMethod.GET, "/v1/health", Access.OPEN, "HEALTH").handle(this::handleHealth));
        routes.add(Route.of(HttpMethod.GET, "/v1/version", Access.OPEN, "VERSION").handle(this::handleVersion));
        routes.add(Route.of(HttpMethod.GET, "/metrics", Access.OPEN, "METRICS").handle(this::handleMetrics));
    }

    /**
     * @param context The request.
     * @return Whether the service and what it depends on work.
     */

    private MessageResponse handleHealth(ApiContext context) {
        return new HealthResponse("UP", health.getDatabaseState(), health.getHubState());
    }

    /**
     * @param context The request.
     * @return Which release answers.
     */

    private MessageResponse handleVersion(ApiContext context) {
        return new VersionResponse(VERSION, CONTRACT);
    }

    /**
     * @param context The request.
     * @return The counters, when the operator turned them on.
     */

    private MessageResponse handleMetrics(ApiContext context) {
        // Without the setting the path does not exist.
        if (!metrics.isEnabled()) throw ApiException.missing();

        return new TextResponse(METRICS_TYPE, metrics.describe());
    }
}
