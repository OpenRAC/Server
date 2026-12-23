package com.openrac.api.service.moderation;

import com.openrac.api.model.auth.StaffPrincipal;
import com.openrac.api.model.message.moderation.ReportDecisionResponse;
import com.openrac.api.model.message.moderation.ReportResponse;
import com.openrac.api.model.moderation.ReportDecision;
import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.PageRequest;
import com.openrac.api.service.staff.AuthorityService;
import com.openrac.api.system.constants.ModerationConstants;
import com.openrac.api.utils.JsonUtils;
import com.openrac.api.utils.TimeUtils;
import com.openrac.common.database.Sql;
import com.openrac.common.database.moderation.ReportDao;
import com.openrac.common.database.moderation.ReportRow;
import com.openrac.common.database.moderation.ReviewedReportRow;
import com.openrac.common.net.packets.model.moderation.ReportEvidence;

import java.util.List;
import java.util.Objects;

/**
 * Shows staff what players report, and closes the cases. A sanction is a decision of its own.
 */

public final class ReportReviewService {
    private static final String PENDING = "PENDING";

    private final AuthorityService authority;

    /**
     * @param authority Knows which servers an operator covers.
     */

    public ReportReviewService(AuthorityService authority) {
        this.authority = authority;
    }

    /**
     * @param sql The request's transaction.
     * @param actor The operator.
     * @param page Which part of the list.
     * @return The reports of the operator's servers, the open ones first, and one more when there are.
     */

    public List<ReportResponse> getReports(Sql sql, StaffPrincipal actor, PageRequest page) {
        List<String> scopes = authority.getAppointment(sql, actor.id()).scopes();
        return new ReportDao(sql).findAll(scopes, getOldest(), page.getProbe(), page.offset()).stream().map(ReportReviewService::describe).toList();
    }

    /**
     * Closes a report. The request's audit entry is what records the decision.
     * @param sql The request's transaction, holding the staff lock.
     * @param actor The operator.
     * @param id The report.
     * @param decision Whether it was right.
     * @return The report's new state.
     */

    public ReportDecisionResponse review(Sql sql, StaffPrincipal actor, String id, ReportDecision decision) {
        ReviewedReportRow reviewed = new ReportDao(sql).find(id, getOldest());
        if (reviewed == null) throw ApiException.missing();

        ReportRow report = reviewed.report();
        authority.getAppointment(sql, actor.id()).require(report.scope());
        // Nobody judges a case they are part of.
        if (report.subject() == actor.id() || report.reporter() == actor.id()) throw ApiException.forbidden();
        if (reviewed.decision() != null) throw new ApiException(409, "ALREADY_REVIEWED", "Another admin reviewed this report.");

        return new ReportDecisionResponse(decision.getAction());
    }

    /**
     * @return When the oldest report with its evidence was filed.
     */

    private static long getOldest() {
        return System.currentTimeMillis() - ModerationConstants.REPORT_RETENTION;
    }

    /**
     * @param reviewed A report and its decision.
     * @return It as staff see it.
     */

    private static ReportResponse describe(ReviewedReportRow reviewed) {
        ReportRow report = reviewed.report();
        return new ReportResponse(report.id(), report.scope(), report.reporter(), report.subject(), report.reporterSession(), report.subjectSession(),
                report.room(), report.reason(), TimeUtils.toIso(report.issued()), Objects.requireNonNullElse(reviewed.decision(), PENDING),
                List.of(JsonUtils.fromJson(report.evidence(), ReportEvidence[].class)));
    }
}
