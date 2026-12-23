package com.openrac.api;

import com.openrac.hub.database.Sql;
import com.openrac.identity.PlayerKeys;
import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.model.Admin;
import com.openrac.utils.logger.Log;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

/** The combined server shares one queue and decision log with the web API. */
public final class GameReports {
    private final Sql sql;
    private final String scope;
    private final Decision decision;

    /** The private game fields stay out of the web response and audit. */
    public record Detail(String from, String to, String reporter, String player, int category, String note,
                         String states, int generation, int slot, List<Integer> traffic, boolean share) {}

    /** A game handle names one report across restarts and page changes. */
    public record Pending(int number, String id, long issued, int observer, int subject, List<Admin.Evidence> chat, Detail detail) {}

    /** Apply a committed decision to the region's trust records. */
    public interface Decision {
        /** Apply one decision after releasing the database lock. */
        void apply(Pending report, String reviewer, boolean accepted);
    }

    GameReports(Sql sql, String scope, Decision decision) {
        this.sql = sql;
        this.scope = scope;
        this.decision = decision;
    }

    private static final String CASES = """
            SELECT p.*, d.case_number, d.detail FROM player_reports p
            JOIN game_report_details d ON d.report_id = p.id
            WHERE p.server_scope = ? AND p.issued > ?
            """;
    private static final String OPEN = """
            AND NOT EXISTS (SELECT 1 FROM admin_audit a WHERE a.target = p.id
                AND a.action IN ('REPORT_ACCEPT', 'REPORT_DISMISS') AND a.result = 'OK')
            """;

    private static Pending read(ResultSet row) throws SQLException {
        return new Pending(row.getInt("case_number"), row.getString("id"), row.getLong("issued"),
                row.getInt("reporter_session"), row.getInt("subject_session"),
                List.of(Router.json.fromJson(row.getString("evidence"), Admin.Evidence[].class)),
                Router.json.fromJson(row.getString("detail"), Detail.class));
    }

    private static long cutoff() {
        return System.currentTimeMillis() - 90 * AdminService.DAY;
    }

    /** @return Pending cases for this registration only. */
    public List<Pending> pending() {
        return sql.queryAll(CASES + OPEN + " ORDER BY d.case_number", GameReports::read, scope, cutoff());
    }

    /** Store only evidence that the region has verified for this recipient. */
    public boolean submit(String group, long reporter, long subject, int observer, int target, String room, String reason,
                          long issued, List<Admin.Evidence> chat, Detail detail) {
        String evidence = Router.json.toJson(chat);
        if (chat.size() > NetworkConstants.MAX_EVIDENCE || evidence.length() > NetworkConstants.EVIDENCE_BYTES
                || chat.stream().anyMatch(line -> !PlayerKeys.hash(line.record()).equals(line.digest()))) return false;
        String hash = PlayerKeys.hash(scope + "/" + group);
        boolean[] saved = {false};
        sql.transaction(tx -> {
            Operators.lock(tx);
            if (tx.queryOne(CASES + " AND d.group_hash = ? LIMIT 1", row -> true, scope, issued - AdminService.DAY, hash) != null) return;
            if (tx.queryOne("SELECT count(*) FROM (" + CASES + OPEN + ") cases", row -> row.getInt(1), scope, cutoff()) >= 256) return;
            String id = UUID.randomUUID().toString();
            tx.update("INSERT INTO player_reports VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", id, scope, reporter, subject,
                    observer, target, room, reason, issued, evidence, PlayerKeys.hash(hash + "/" + id));
            tx.update("INSERT INTO game_report_details(report_id, group_hash, detail) VALUES (?, ?, ?)", id, hash, Router.json.toJson(detail));
            Operators.audit(tx, reporter > 0 ? Long.toString(reporter) : "guest-" + observer, "REPORT", id, scope, "OK", "");
            saved[0] = true;
        });
        return saved[0];
    }

    /** Serialize with web decisions and exclude participants by both account and player identity. */
    public boolean review(int number, long account, String reviewer, boolean accept) {
        Pending[] result = new Pending[1];
        sql.transaction(tx -> {
            Operators.lock(tx);
            Pending item = tx.queryOne(CASES + OPEN + " AND d.case_number = ?", row -> {
                if (account > 0 && (account == row.getLong("reporter") || account == row.getLong("subject"))) return null;
                return read(row);
            }, scope, cutoff(), number);
            if (item == null || reviewer.equals(item.detail.from) || reviewer.equals(item.detail.to)) return;
            Operators.audit(tx, account > 0 ? Long.toString(account) : "region", accept ? "REPORT_ACCEPT" : "REPORT_DISMISS",
                    item.id, "In-game review", "OK", "");
            result[0] = item;
        });
        if (result[0] == null) return false;
        decision.apply(result[0], reviewer, accept);
        return true;
    }

    /** Only a local game case contributes to this region's trust scores. */
    void reviewed(String id, String actor, boolean accepted) {
        try {
            Pending item = sql.queryOne(CASES + " AND p.id = ?", GameReports::read, scope, cutoff(), id);
            if (item != null) decision.apply(item, "a:" + actor, accepted);
        } catch (RuntimeException unavailable) {
            Log.warning("Could not update regional trust after report review.");
        }
    }
}
