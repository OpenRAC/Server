package com.openrac.api;

import com.openrac.fairplay.Evidence;
import com.openrac.fairplay.Trust;
import com.openrac.hub.database.Sql;
import com.openrac.hub.indexer.Ingest;
import com.openrac.net.packets.model.Admin;
import com.openrac.results.SignedResult;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Review projections over the same retained event ids as fairplay/events. */
final class FairPlay {
    private static final String INTEGRITY = "SERVER_INTEGRITY";
    // Earlier hubs also marked missing and tied replies as flags.
    private static final String FLAG = "fair_source <> '' AND (event_type <> 'INTEGRITY' OR reason = 'MISMATCH')";

    private FairPlay() {}

    /** Only validated attachments and actual challenge outcomes become flags. */
    static String source(Admin.Event event) {
        if (event.type() == Admin.Kind.INTEGRITY && event.reason().equals("MISMATCH")) return INTEGRITY;
        return event.evidence() == null ? "" : event.channel();
    }

    /** One authenticated account on one registration. Reporters never grade one another. */
    static Trust trust(Sql sql, String registration, long account, long now) {
        return trust(sql, registration, Set.of(account), now).get(account);
    }

    /**
     * @param sql Telemetry store.
     * @param registration Hub boot and registration id.
     * @param accounts Distinct accounts in a bounded heartbeat.
     * @param now Current UTC milliseconds.
     * @return The same trust projection used for reviews, in one round trip.
     */

    private static Map<Long, Trust> trust(Sql sql, String registration, Set<Long> accounts, long now) {
        Map<Long, Trust> result = new HashMap<>();
        // Bind every id, including reporters absent from the local directory.
        String rows = String.join(",", Collections.nCopies(accounts.size(), "(CAST(? AS BIGINT))"));
        List<Object> parameters = new java.util.ArrayList<>(Collections.nCopies(6, registration));
        parameters.addAll(accounts);
        sql.queryAll("""
                SELECT p.id, a.created_at,
                    (SELECT COUNT(*) FROM fair_matches WHERE registration = ? AND account_id = p.id),
                    (SELECT COUNT(*) FROM telemetry_events WHERE registration = ? AND account_id = p.id AND event_type = 'ROOM' AND reason = 'KICK'),
                    (SELECT COUNT(*) FROM telemetry_events WHERE registration = ? AND account_id = p.id AND %s),
                    (SELECT COUNT(*) FROM telemetry_events WHERE registration = ? AND account_id = p.id AND verdict = 'CONFIRMED'),
                    (SELECT COUNT(*) FROM telemetry_events WHERE registration = ? AND reporter = p.id AND verdict = 'CONFIRMED'),
                    (SELECT COUNT(*) FROM telemetry_events WHERE registration = ? AND reporter = p.id AND verdict = 'FALSE')
                FROM (VALUES %s) AS p(id) LEFT JOIN accounts a ON a.id = p.id
                """.formatted(FLAG, rows), row -> {
            Timestamp created = row.getTimestamp(2);
            // Unknown reporters start with the neutral age adjustment.
            long age = created == null ? 0 : Math.max(0, now - created.getTime()) / Analytics.DAY;
            result.put(row.getLong(1), new Trust(row.getLong(3), row.getLong(4), row.getLong(5), row.getLong(6), row.getLong(7), row.getLong(8), age));
            return true;
        }, parameters.toArray());
        return result;
    }

    /**
     * @param sql Telemetry store.
     * @param hub Authenticated administration link.
     * @param boot Hub lifetime that issued the registration.
     * @param server Opted-in official server.
     * @param now Current UTC milliseconds.
     */

    static void publish(Sql sql, HubLink hub, String boot, Admin.Server server, long now) {
        Set<Long> accounts = Dashboard.members(server).stream().map(Admin.Member::account).filter(id -> id > 0).collect(java.util.stream.Collectors.toSet());
        // Empty servers and guest-only lobbies need no private data.
        if (accounts.isEmpty()) return;

        Map<Long, Integer> values = new HashMap<>();
        trust(sql, boot + "/" + server.id(), accounts, now).forEach((id, trust) -> values.put(id, trust.score()));
        Admin.Scores snapshot = new Admin.Scores(boot, now + Admin.SCORE_LIFETIME_MS, values);
        hub.execute(new Admin.Command(0, Admin.Action.TRUST, server.id(), "", 0, "", null, snapshot));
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
                SELECT * FROM telemetry_events WHERE %s AND happened >= ?
                AND (? = '' OR fair_source = ?) AND (? = 0 OR server_id = ?)
                ORDER BY id DESC LIMIT ? OFFSET ?
                """.formatted(FLAG), row -> describe(row, live), input.time("from", 0), source, source, server, server, input.limit() + 1, input.offset()));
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
    static Object evidence(Input input, Sql sql, Dashboard live, boolean memory) {
        Map<String, Object> result = sql.queryOne("SELECT * FROM telemetry_events WHERE id = ? AND " + FLAG, row -> {
            Map<String, Object> dto = describe(row, live);
            String json = row.getString("fair_evidence");
            Evidence e = Router.json.fromJson(json, Evidence.class);
            if (e != null) {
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
                UUID id = row.getObject("result_id", UUID.class);
                // Guests and untracked matches cannot establish signed participation.
                if (id != null) attach(dto, indexed(sql, memory, id), id, account, row.getLong("happened"), e);
            }
            return dto;
        }, Input.id(input.target));
        if (result == null) throw Problem.missing();
        return result;
    }

    /**
     * @param sql Request transaction.
     * @param memory Whether to use the co-located hub index.
     * @param id Exact result reference from the region.
     * @return The envelope accepted by the hub, absent after deletion.
     */

    private static SignedResult indexed(Sql sql, boolean memory, UUID id) {
        // A separate memory API has no access to the hub's index.
        if (memory) {
            Ingest index = Ingest.current();
            return index == null ? null : index.result(id);
        }

        return sql.queryOne("SELECT envelope FROM signed_results WHERE match_id = ?", row -> SignedResult.read(row.getBytes(1)), id);
    }

    /**
     * @param dto Evidence response.
     * @param result Accepted envelope, possibly still awaiting delivery.
     * @param id Match identifier recorded with the observation.
     * @param account Subject's authenticated account.
     * @param time Observation time in UTC milliseconds.
     * @param evidence Optional samples, absent for challenge rounds.
     */

    private static void attach(Map<String, Object> dto, SignedResult result, UUID id, long account, long time, Evidence evidence) {
        // The signed scoreboard establishes participation only.
        if (result == null || !result.verified()) return;

        SignedResult.Match match = result.match();
        if (!id.equals(match.id()) || time < match.start() || time > match.end()) return;

        // The two disc overlays share the same level within each decade.
        if (evidence != null && (evidence.mode() != match.mode() || evidence.map() % 10 != match.map() % 10)) return;

        for (SignedResult.Row row : match.roster()) {
            // Never attribute a local guest's samples to the primary player.
            if (row.seat().account() != account || evidence != null && evidence.slot() >= 0 && evidence.slot() != row.seat().slot()) continue;

            dto.put("signedResult", Map.of("id", id, "complete", match.complete(), "participation", row.state(), "playedMs", row.played(),
                    "slot", row.seat().slot(), "kills", row.score().kills(), "deaths", row.score().deaths(), "endedAt", Dashboard.iso(match.end())));
            return;
        }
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
