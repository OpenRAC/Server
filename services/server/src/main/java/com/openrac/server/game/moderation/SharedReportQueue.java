package com.openrac.server.game.moderation;

import com.openrac.api.service.ReportService;
import com.openrac.common.net.packets.model.moderation.GameModeration.Command;
import com.openrac.server.database.moderation.AuditEntry;
import com.openrac.server.database.moderation.ModerationStore;
import com.openrac.server.database.moderation.ReportCase;
import com.openrac.server.database.moderation.ReportSource;
import com.openrac.server.game.session.Session;

import java.util.List;
import java.util.function.Function;

/**
 * The review queue in the API's database, which the website's staff and the in-game menu both work
 * through. Reviews still change this server's own trust records.
 */

final class SharedReportQueue implements ReportQueue {
    private final ModerationStore store;
    private final TrustLedger trust;
    private final ReportService service;

    /**
     * @param store Where reviews are logged.
     * @param trust The records a review changes.
     * @param connector Opens the API's queue, given what to do with each decision.
     */

    SharedReportQueue(ModerationStore store, TrustLedger trust, Function<ReportService.Decision, ReportService> connector) {
        this.store = store;
        this.trust = trust;

        service = connector.apply(this::applyDecision);
    }

    /**
     * Queues a case, one per group and day.
     * @param report The case.
     * @param reporter The reporter's account, 0 for a guest or the server.
     * @param player The reported player.
     * @return Whether it was taken.
     */

    @Override
    public boolean submit(ReportCase report, long reporter, Session player) {
        ReportSource source = report.source();
        ReportService.Detail detail = new ReportService.Detail(report.from(), report.to(), report.reporter(), report.player(), report.reason(),
                report.note(), report.states(), source.generation(), source.slot(), report.traffic(), report.share());

        String room = player.getParty() == null ? "" : player.getParty().getCode();
        // The website shows the reason and the note as one line.
        String reason = report.getReason().name() + (report.note().isBlank() ? "" : " · " + report.note());

        return service.submit(report.group(), reporter, player.getAccountId(), source.observer(), source.subject(), room, reason, report.time(),
                report.chat(), detail);
    }

    /**
     * Decides a case. The service refuses a reviewer who sent it or is its subject.
     * @param audit The decision, for the reviewer's subject key.
     * @param account The reviewer's account, 0 for none.
     * @param id The case's number.
     * @param accepted Whether the report was right.
     * @return Whether the decision was saved.
     */

    @Override
    public boolean review(AuditEntry audit, long account, int id, boolean accepted) {
        return service.review(id, account, audit.actor(), accepted);
    }

    /**
     * Applies a decision from the website or the menu to this server's records.
     * @param row The decided case.
     * @param reviewer The reviewer's subject key.
     * @param accepted Whether the report was right.
     */

    private void applyDecision(ReportService.Pending row, String reviewer, boolean accepted) {
        AuditEntry audit = new AuditEntry(System.currentTimeMillis(), reviewer, "Operator", Command.REVIEW.name(), row.id(), 0,
                AuditLog.describeReview(accepted));
        ReportCase report = toCase(row);

        store.commit(audit, state -> trust.applyReview(state, report, accepted));
    }

    /**
     * Reads a database row back as this server's kind of case.
     * @param row The row.
     * @return The case.
     */

    private static ReportCase toCase(ReportService.Pending row) {
        ReportService.Detail detail = row.detail();
        ReportSource source = new ReportSource(row.observer(), row.subject(), detail.generation(), detail.slot());

        return new ReportCase(row.number(), row.id(), detail.from(), detail.to(), detail.reporter(), detail.player(), detail.category(), detail.note(),
                row.issued(), row.chat(), detail.states(), source, detail.traffic(), detail.share());
    }

    /**
     * @return The cases waiting, oldest first.
     */

    @Override
    public List<ReportCase> getPending() {
        return service.pending().stream().map(SharedReportQueue::toCase).toList();
    }
}
