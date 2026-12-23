package com.openrac.server.game.moderation;

import com.openrac.server.database.moderation.AuditEntry;
import com.openrac.server.database.moderation.ModerationState;
import com.openrac.server.database.moderation.ModerationStore;
import com.openrac.server.database.moderation.ReportCase;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.ModerationConstants;

import java.util.List;

/**
 * The review queue in this server's own policy file. Its methods lock, so two reports of one group
 * cannot both pass the check.
 */

final class LocalReportQueue implements ReportQueue {
    private final ModerationStore store;
    private final TrustLedger trust;

    /**
     * @param store Where the cases are kept.
     * @param trust The records a review changes.
     */

    LocalReportQueue(ModerationStore store, TrustLedger trust) {
        this.store = store;
        this.trust = trust;
    }

    /**
     * Queues a case, one per group and day.
     * @param report The case.
     * @param reporter Unused: the file knows players by their subject keys.
     * @param player Unused, for the same reason.
     * @return Whether it was taken.
     */

    @Override
    public synchronized boolean submit(ReportCase report, long reporter, Session player) {
        ModerationState current = store.getState();

        // An unread queue must not grow without end.
        if (current.getPending().size() >= ModerationConstants.MAX_PENDING_REPORTS) return false;
        // A whole lobby reporting one player is still one case.
        if (current.getGroups().getOrDefault(report.group(), 0L) > report.time()) return false;

        return store.commit(null, state -> {
            state.getGroups().put(report.group(), report.time() + ModerationConstants.REPORT_REPEAT_MS);
            state.getPending().add(report.withId(state.takeNumber()));
        });
    }

    /**
     * Decides a case. Nobody reviews a report they sent or are the subject of.
     * @param audit The decision.
     * @param account Unused: the audit names the reviewer.
     * @param id The case's number.
     * @param accepted Whether the report was right.
     * @return Whether the decision was saved.
     */

    @Override
    public synchronized boolean review(AuditEntry audit, long account, int id, boolean accepted) {
        ReportCase report = getPending().stream().filter(each -> each.id() == id).findFirst().orElse(null);

        // Somebody else may have decided it already.
        if (report == null || audit.actor().equals(report.from()) || audit.actor().equals(report.to())) return false;

        return store.commit(audit, state -> {
            state.getPending().remove(report);
            trust.applyReview(state, report, accepted);
        });
    }

    /**
     * @return The cases waiting, oldest first.
     */

    @Override
    public List<ReportCase> getPending() {
        return List.copyOf(store.getState().getPending());
    }
}
