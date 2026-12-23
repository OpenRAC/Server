package com.openrac.api.controllers;

import io.netty.handler.codec.http.HttpMethod;

import com.openrac.api.model.auth.Role;
import com.openrac.api.model.message.MessageResponse;
import com.openrac.api.model.moderation.ReportDecision;
import com.openrac.api.model.request.ReportReviewRequest;
import com.openrac.api.net.http.ApiContext;
import com.openrac.api.net.http.AuditRecord;
import com.openrac.api.net.http.Route;
import com.openrac.api.net.http.RouteTable;
import com.openrac.api.service.ReportService;
import com.openrac.api.service.moderation.ReportReviewService;

import java.util.function.Supplier;

/**
 * What players report about each other.
 */

public final class ReportController implements Controller {
    private final ReportReviewService reports;
    private final Supplier<ReportService> queue;
    private final ChangeNotifier notifier;

    /**
     * @param reports Finds the reports, and closes them.
     * @param queue The game server's own queue, or null when none runs in this process.
     * @param notifier Tells the dashboards.
     */

    public ReportController(ReportReviewService reports, Supplier<ReportService> queue, ChangeNotifier notifier) {
        this.reports = reports;
        this.queue = queue;
        this.notifier = notifier;
    }

    /**
     * Declares this resource's routes.
     * @param routes The table to add them to.
     */

    @Override
    public void register(RouteTable routes) {
        routes.add(Route.staff(HttpMethod.GET, "/v1/reports", "REPORTS").requires(Role.Permission.KICK).handle(this::handleList));
        routes.add(Route.staff(HttpMethod.POST, "/v1/reports/{report:report}/review", "REPORT_REVIEW").requires(Role.Permission.PERSONAL_DATA)
                .regional().then(this::notifyServer, notifier::announce).handle(this::handleReview));
    }

    /**
     * Tells the game server in this process that one of its cases is closed.
     * @param change The committed decision.
     */

    private void notifyServer(AuditRecord change) {
        ReportService local = queue.get();
        // Servers elsewhere learn nothing from a review.
        if (local != null) local.reviewed(change.getTarget(), change.getActor(), change.getAction().equals(ReportDecision.ACCEPT.getAction()));
    }

    /**
     * @param context The request.
     * @return The reports of the operator's servers, the open ones first.
     */

    private MessageResponse handleList(ApiContext context) {
        // The evidence holds what players wrote, so every look is on record.
        context.getAudit().reveal();
        return context.getPage().toResponse(reports.getReports(context.getSql(), context.getStaff(), context.getPage()));
    }

    /**
     * @param context The request.
     * @return The report's new state.
     */

    private MessageResponse handleReview(ApiContext context) {
        ReportReviewRequest request = ReportReviewRequest.parse(context.getBody());
        context.getAudit().setReason(request.reason());
        MessageResponse decision = reports.review(context.getSql(), context.getStaff(), context.getRequest().getParameter("report"), request.decision());
        // The audit entry itself is what closes the report.
        context.getAudit().setAction(request.decision().getAction());
        return decision;
    }
}
