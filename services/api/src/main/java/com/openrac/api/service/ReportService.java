package com.openrac.api.service;

import com.openrac.api.model.moderation.ReportDecision;
import com.openrac.api.system.constants.ModerationConstants;
import com.openrac.api.utils.JsonUtils;
import com.openrac.api.utils.ServerSnapshots;
import com.openrac.common.database.Sql;
import com.openrac.common.database.audit.AuditDao;
import com.openrac.common.database.audit.AuditRow;
import com.openrac.common.database.moderation.ReportCaseDao;
import com.openrac.common.database.moderation.ReportCaseRow;
import com.openrac.common.database.moderation.ReportDao;
import com.openrac.common.database.moderation.ReportRow;
import com.openrac.common.database.staff.StaffDao;
import com.openrac.common.net.packets.model.moderation.ReportEvidence;
import com.openrac.common.system.constants.SanctionConstants;
import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.common.utils.logger.Log;

import java.util.List;
import java.util.UUID;

/**
 * The report queue of the game server in this process. Staff see the same cases in the game and on
 * the website, and close each of them once.
 */

public final class ReportService {
    private static final String REGION_ACTOR = "region"; // A reviewer known only by its key.

    private final Sql sql;
    private final String scope;
    private final Decision decision;

    /**
     * @param sql The pool.
     * @param scope The server's registration.
     * @param decision Told about every closed case.
     */

    public ReportService(Sql sql, String scope, Decision decision) {
        this.sql = sql;
        this.scope = scope;
        this.decision = decision;
    }

    /**
     * @return This server's open cases, the oldest first.
     */

    public List<Pending> pending() {
        return new ReportCaseDao(sql).findOpen(scope, getOldest()).stream().map(ReportService::describe).toList();
    }

    /**
     * Opens a case, unless the same players already have one.
     * @param group What reports about the same thing share.
     * @param reporter The account that reports, zero for a guest.
     * @param subject The account that is reported, zero for a guest.
     * @param observer The reporter's connection.
     * @param target The reported player's connection.
     * @param room Their room.
     * @param reason What the reporter chose.
     * @param issued When, in milliseconds since 1970.
     * @param chat What the reporter was shown of the other's messages.
     * @param detail What only the game needs to know.
     * @return Whether a case was opened.
     */

    public boolean submit(String group, long reporter, long subject, int observer, int target, String room, String reason,
                          long issued, List<ReportEvidence> chat, Detail detail) {
        String evidence = JsonUtils.toJson(chat);
        boolean tooMuch = chat.size() > SanctionConstants.MAX_EVIDENCE || evidence.length() > SanctionConstants.EVIDENCE_BYTES;
        // A changed line no longer matches its digest.
        if (tooMuch || chat.stream().anyMatch(line -> !PlayerKeys.hash(line.record()).equals(line.digest()))) return false;

        String groupHash = PlayerKeys.hash(scope + "/" + group);
        return sql.compute(transaction -> {
            new StaffDao(transaction).lock();
            ReportCaseDao cases = new ReportCaseDao(transaction);
            if (cases.hasGroup(scope, issued - ModerationConstants.REPORT_GROUP_WINDOW, groupHash)) return false;
            // A flood must not bury the cases staff can still handle.
            if (cases.countOpen(scope, getOldest()) >= ModerationConstants.MAX_OPEN_CASES) return false;

            String id = UUID.randomUUID().toString();
            new ReportDao(transaction).insert(new ReportRow(id, scope, reporter, subject, observer, target, room, reason, issued, evidence,
                    PlayerKeys.hash(groupHash + "/" + id)));
            cases.insert(id, groupHash, JsonUtils.toJson(detail));
            String actor = reporter > 0 ? Long.toString(reporter) : ServerSnapshots.getGuestHandle(observer);
            new AuditDao(transaction).insert(new AuditRow(actor, "REPORT", id, scope, AuditRow.OK, ""));
            return true;
        });
    }

    /**
     * Closes a case from inside the game.
     * @param number The case.
     * @param account The reviewer's account, zero without one.
     * @param reviewer The reviewer's identity in the game.
     * @param accept Whether the report was right.
     * @return Whether this call closed it.
     */

    public boolean review(int number, long account, String reviewer, boolean accept) {
        Pending closed = sql.compute(transaction -> {
            new StaffDao(transaction).lock();
            ReportCaseRow found = new ReportCaseDao(transaction).findOpen(scope, getOldest(), number);
            if (found == null || isParty(found, account, reviewer)) return null;

            String actor = account > 0 ? Long.toString(account) : REGION_ACTOR;
            new AuditDao(transaction).insert(new AuditRow(actor, ReportDecision.of(accept).getAction(), found.report().id(), "In-game review",
                    AuditRow.OK, ""));
            return describe(found);
        });
        if (closed == null) return false;

        decision.apply(closed, reviewer, accept);
        return true;
    }

    /**
     * Passes a decision made on the website on to the game, when the case belongs to this server.
     * @param id The report.
     * @param actor The operator's account.
     * @param accepted Whether the report was right.
     */

    public void reviewed(String id, String actor, boolean accepted) {
        try {
            ReportCaseRow found = new ReportCaseDao(sql).findByReport(scope, getOldest(), id);
            if (found != null) decision.apply(describe(found), "a:" + actor, accepted);
        } catch (RuntimeException unavailable) {
            // The decision itself is already on record.
            Log.warning("Could not update regional trust after report review.");
        }
    }

    /**
     * Nobody judges a case they are part of, under either identity.
     * @param found A case.
     * @param account The reviewer's account, zero without one.
     * @param reviewer The reviewer's identity in the game.
     * @return Whether the reviewer reported it, or is reported in it.
     */

    private static boolean isParty(ReportCaseRow found, long account, String reviewer) {
        ReportRow report = found.report();
        if (account > 0 && (account == report.reporter() || account == report.subject())) return true;

        Detail detail = readDetail(found);
        return reviewer.equals(detail.from) || reviewer.equals(detail.to);
    }

    /**
     * @return When the oldest report with its evidence was filed.
     */

    private static long getOldest() {
        return System.currentTimeMillis() - ModerationConstants.REPORT_RETENTION;
    }

    /**
     * @param found A case.
     * @return It as the game shows it.
     */

    private static Pending describe(ReportCaseRow found) {
        ReportRow report = found.report();
        return new Pending(found.number(), report.id(), report.issued(), report.reporterSession(), report.subjectSession(),
                List.of(JsonUtils.fromJson(report.evidence(), ReportEvidence[].class)), readDetail(found));
    }

    /**
     * @param found A case.
     * @return What only the game needs to know about it.
     */

    private static Detail readDetail(ReportCaseRow found) {
        return JsonUtils.fromJson(found.detail(), Detail.class);
    }

    /**
     * What only the game needs to know about a report. Neither the website nor the audit shows it.
     * @param from Who reports, as the game identifies players.
     * @param to Who is reported.
     * @param reporter The reporter's name.
     * @param player The reported player's name.
     * @param category What the reporter chose.
     * @param note What the reporter wrote.
     * @param states What both were doing.
     * @param generation The room's game at the time.
     * @param slot The reported player's place in it.
     * @param traffic The reported player's message counts.
     * @param share Whether the reporter shared what was said.
     */

    public record Detail(String from, String to, String reporter, String player, int category, String note,
                         String states, int generation, int slot, List<Integer> traffic, boolean share) {}

    /**
     * An open case. Its number survives restarts, so a command can name it.
     * @param number The case.
     * @param id The report behind it.
     * @param issued When it was filed.
     * @param observer The reporter's connection.
     * @param subject The reported player's connection.
     * @param chat What the reporter was shown of the other's messages.
     * @param detail What only the game needs to know.
     */

    public record Pending(int number, String id, long issued, int observer, int subject, List<ReportEvidence> chat, Detail detail) {}

    /**
     * What a game server does once a case is closed.
     */

    @FunctionalInterface
    public interface Decision {
        /**
         * Runs after the database is released.
         * @param report The closed case.
         * @param reviewer Who closed it, as the game identifies players.
         * @param accepted Whether the report was right.
         */

        void apply(Pending report, String reviewer, boolean accepted);
    }
}
