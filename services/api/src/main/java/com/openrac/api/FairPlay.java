package com.openrac.api;

import com.openrac.fairplay.Evidence;
import com.openrac.fairplay.Trust;
import com.openrac.hub.database.Sql;
import com.openrac.net.packets.model.Admin;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Review projections over the same retained event ids as fairplay/events. */
final class FairPlay {
    private static final String INTEGRITY = "SERVER_INTEGRITY";

    private FairPlay() {}

    /** Only validated attachments and actual challenge outcomes become flags. */
    static String source(Admin.Event event) {
        if (event.type() == Admin.Kind.INTEGRITY && !event.reason().equals("PASS")) return INTEGRITY;
        return event.evidence() == null ? "" : event.channel();
    }

    /** One authenticated account on one registration. Reporters never grade one another. */
    static Trust trust(Sql sql, String registration, long account, long now) {
        Timestamp created = sql.queryOne("SELECT created_at FROM accounts WHERE id = ?", row -> row.getTimestamp(1), account);
        long age = created == null ? 0 : Math.max(0, now - created.getTime()) / Analytics.DAY;
        long matches = sql.queryOne("SELECT COUNT(*) FROM fair_matches WHERE registration = ? AND account_id = ?",
                row -> row.getLong(1), registration, account);
        return sql.queryOne("""
                SELECT COUNT(CASE WHEN account_id = ? AND event_type = 'ROOM' AND reason = 'KICK' THEN 1 END),
                       COUNT(CASE WHEN account_id = ? AND fair_source <> '' THEN 1 END),
                       COUNT(CASE WHEN account_id = ? AND verdict = 'CONFIRMED' THEN 1 END),
                       COUNT(CASE WHEN reporter = ? AND verdict = 'CONFIRMED' THEN 1 END),
                       COUNT(CASE WHEN reporter = ? AND verdict = 'FALSE' THEN 1 END)
                FROM telemetry_events WHERE registration = ? AND (account_id = ? OR reporter = ?)
                """, row -> new Trust(matches, row.getLong(1), row.getLong(2), row.getLong(3), row.getLong(4), row.getLong(5), age),
                account, account, account, account, account, registration, account, account);
    }

    /** Weight is frozen at receipt. Guest reporters cannot build a reputation. */
    static double weight(Sql sql, String registration, Evidence evidence, long now) {
        if (evidence == null || evidence.mask() == 0) return 0;
        if (evidence.reporter() == 0) return 0.25;
        return trust(sql, registration, evidence.reporter(), now).accuracy();
    }

    /** Descending, bounded history with the same cursor convention as the events list. */
    static Object flags(Input input, Sql sql, Dashboard live) {
        input.query("source", "from", "server");
        String source = input.get("source");
        if (!Set.of("", Evidence.GAP, Evidence.CLAIM, Evidence.IDLE, INTEGRITY).contains(source)) throw Problem.invalid();
        long server = input.get("server").isEmpty() ? 0 : Input.id(input.get("server"));
        return input.slice(sql.queryAll("""
                SELECT * FROM telemetry_events WHERE fair_source <> '' AND happened >= ?
                AND (? = '' OR fair_source = ?) AND (? = 0 OR server_id = ?)
                ORDER BY id DESC LIMIT ? OFFSET ?
                """, row -> describe(row, live), input.time("from", 0), source, source, server, server, input.limit() + 1, input.offset()));
    }

    private static Map<String, Object> describe(ResultSet row, Dashboard live) throws SQLException {
        Map<String, Object> dto = History.rowEvent(row);
        dto.put("serverName", live.serverName(row.getInt("server_id")));
        dto.put("source", row.getString("fair_source"));
        dto.put("verdict", row.getString("verdict"));
        dto.put("weight", row.getDouble("report_weight"));
        return dto;
    }

    /** A claim is explicitly attributed. Gap durations and integrity rounds are region evidence. */
    static Object evidence(Input input, Sql sql, Dashboard live) {
        Map<String, Object> result = sql.queryOne("SELECT * FROM telemetry_events WHERE id = ? AND fair_source <> ''", row -> {
            Map<String, Object> dto = describe(row, live);
            String json = row.getString("fair_evidence");
            if (json != null) {
                Evidence e = Router.json.fromJson(json, Evidence.class);
                dto.put("generation", Integer.toUnsignedLong(e.generation()));
                dto.put("slot", e.slot());
                dto.put("map", e.map());
                dto.put("mode", e.mode());
                dto.put("reporter", e.reporter());
                dto.put("reporterSession", e.reporterSession());
                dto.put("checks", Evidence.checks(e.mask()));
                dto.put("durationMs", e.durationMs());
                dto.put("samples", e.decode());
            } else {
                dto.put("checks", List.of(row.getString("reason")));
                dto.put("samples", List.of());
            }
            long account = row.getLong("account_id");
            if (account > 0) {
                Trust trust = trust(sql, row.getString("registration"), account, System.currentTimeMillis());
                dto.put("trust", trust);
                dto.put("score", trust.score());
            }
            return dto;
        }, Input.id(input.target));
        if (result == null) throw Problem.missing();
        return result;
    }

    /** A single human decision, in the router's audited mutation transaction. Never issues a command. */
    static Object review(Input input, Sql sql, Auth.Principal actor) {
        actor.role().require(Role.Permission.FAIRPLAY_REVIEW);
        input.fields("verdict", "reason");
        String decision = input.text("verdict", 16);
        input.reason = input.text("reason", 512);
        if (!Set.of("CONFIRMED", "FALSE", "INCONCLUSIVE").contains(decision)) throw Problem.invalid();
        long id = Input.id(input.target);
        String state = sql.queryOne("""
                SELECT verdict, account_id, reporter FROM telemetry_events
                WHERE id = ? AND fair_source = 'PLAYER_CLAIM' FOR UPDATE
                """, row -> {
            if (actor.id() == row.getLong("account_id") || actor.id() == row.getLong("reporter")) throw Problem.forbidden();
            return row.getString("verdict");
        }, id);
        if (state == null) throw Problem.missing();
        if (!state.equals("PENDING")) throw new Problem(409, "REVIEWED", "This incident already has a decision.");
        sql.update("UPDATE telemetry_events SET verdict = ?, reviewer = ? WHERE id = ?", decision, actor.id(), id);
        return Map.of("id", id, "verdict", decision);
    }
}
