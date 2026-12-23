package com.openrac.server.game.moderation;

import com.openrac.api.service.ReportService;
import com.openrac.common.net.packets.model.moderation.GameModeration.Reason;
import com.openrac.common.utils.logger.Log;
import com.openrac.server.database.moderation.AuditEntry;
import com.openrac.server.database.moderation.ModerationStore;
import com.openrac.server.database.moderation.ReportCase;
import com.openrac.server.database.moderation.ReportSource;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.ModerationConstants;
import com.openrac.server.utils.TextUtils;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Function;

/**
 * This server's own moderation, whatever the hub decides: its sanctions, its players' trust and its
 * review queue, all kept in one store.
 */

public final class ServerModeration {
    public static final ServerModeration local = new ServerModeration(Path.of(ModerationConstants.MODERATION_DIR),
            ModerationConstants.SERVER_OWNER_KEY, ModerationConstants.APPEAL_URL);

    private final ModerationStore store;
    private final SanctionRules rules;
    private final TrustLedger trust;
    private final ReportQueue ownQueue;
    private final String appeal;

    private volatile ReportQueue queue; // The API's while it runs in this process.

    /**
     * Opens the store of a server.
     * @param directory The folder it is in.
     * @param owner The key that owns the server, empty for none.
     * @param appeal Where players appeal; anything but an https address counts as nowhere.
     */

    public ServerModeration(Path directory, String owner, String appeal) {
        this.appeal = TextUtils.toSecureUrl(appeal);

        store = new ModerationStore(directory);
        rules = new SanctionRules(store, owner, this.appeal);
        trust = new TrustLedger(store);
        ownQueue = new LocalReportQueue(store, trust);
        queue = ownQueue;
    }

    /**
     * Moves the review queue to the API's database. Only the combined server has a local one.
     * @param connector Opens the API's queue, given what to do with each decision.
     */

    public void attachQueue(Function<ReportService.Decision, ReportService> connector) {
        queue = new SharedReportQueue(store, trust, connector);
    }

    /**
     * Stops using the database before the API shuts down.
     */

    public void detachQueue() {
        queue = ownQueue;
    }

    /**
     * Queues a player's report.
     * @param report The case.
     * @param reporter The player who sent it.
     * @param player The reported player.
     * @return Whether it was taken.
     */

    public boolean submitReport(ReportCase report, Session reporter, Session player) {
        return queue.submit(report, reporter.getAccountId(), player);
    }

    /**
     * Queues an integrity outlier for review without changing access or trust.
     * @param host The host whose game data differed.
     */

    public void flagHost(Session host) {
        // A review acts on a key and names a room.
        if (host.getPlayerKey().isEmpty() || host.getParty() == null) return;

        String target = SubjectKeys.ofPlayer(host);
        String group = "integrity/" + host.getParty().getReportGroup() + "/" + target;
        String note = "The host's game data differed from the majority.";
        ReportCase flag = new ReportCase(0, group, "server", target, "Server", host.getName(), Reason.CHEATING.ordinal(), note, System.currentTimeMillis(),
                List.of(), "", ReportSource.withoutSamples(0, host.getId()), List.of(), false);

        try {
            // A full queue refuses it.
            if (queue.submit(flag, 0, host)) return;
        } catch (RuntimeException exception) {
            Log.warning("Integrity review queue unavailable.");
        }

        // Keep the key in the local audit on overflow.
        store.log(new AuditEntry(flag.time(), flag.from(), flag.reporter(), "INTEGRITY_REVIEW", target, 0, note));
    }

    /**
     * Decides a report.
     * @param audit The decision.
     * @param reviewer The player who decided.
     * @param id The case's number.
     * @param accepted Whether the report was right.
     * @return Whether the decision was saved.
     */

    public boolean review(AuditEntry audit, Session reviewer, int id, boolean accepted) {
        return queue.review(audit, reviewer.getAccountId(), id, accepted);
    }

    /**
     * Logs a decision that changes no rule.
     * @param audit The decision.
     * @return Whether it reached the disk.
     */

    public boolean log(AuditEntry audit) {
        return store.log(audit);
    }

    /**
     * Finds a report that waits for a review.
     * @param id The case's number.
     * @return The case, or null.
     */

    public ReportCase findReport(int id) {
        return getPendingReports().stream().filter(report -> report.id() == id).findFirst().orElse(null);
    }

    /**
     * @return The reports waiting for a review, oldest first.
     */

    public List<ReportCase> getPendingReports() {
        return queue.getPending();
    }

    /**
     * @return The sanctions and administrators.
     */

    public SanctionRules getRules() {
        return rules;
    }

    /**
     * @return The players' records.
     */

    public TrustLedger getTrust() {
        return trust;
    }

    /**
     * @return Where players appeal, empty for nowhere.
     */

    public String getAppeal() {
        return appeal;
    }
}
