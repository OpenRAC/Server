package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.request.AuditQuery;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.staff.AuditService;

/**
 * Who did what.
 */

public final class AuditController implements Controller {
    private final AuditService audit;

    /**
     * @param audit Finds the entries.
     */

    public AuditController(AuditService audit) {
        this.audit = audit;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.GET, "/v1/audit", "AUDIT").filters("actor", "action", "target", "from").handle(this::handleList));
    }

    /**
     * @param context The request.
     * @return The entries that match, the latest first.
     */

    private MessageResponse handleList(ApiContext context) {
        return audit.getEntries(context.getSql(), AuditQuery.parse(context.getFilters()));
    }
}
