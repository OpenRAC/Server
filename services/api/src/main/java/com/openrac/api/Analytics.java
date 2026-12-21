package com.openrac.api;

import com.openrac.fairplay.Evidence;
import com.openrac.hub.database.Sql;
import com.openrac.net.packets.model.Admin;
import com.openrac.system.Environment;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Converts cumulative region counters into minute deltas, weighted rates and UTC rollups. */

final class Analytics {
    static final long MINUTE = 60_000;
    static final long HOUR = 60 * MINUTE;
    static final long DAY = 24 * HOUR;
    private static final Set<String> averages = Set.of("concurrency", "match_length", "rtt", "udp_fallback_rate", "retention");
    private static final Set<String> metrics = Set.of("concurrency", "peak_players", "matches", "match_length", "new_players", "returning_players",
            "retention", "rtt", "udp_fallback_rate", "refusals", "integrity_failures", "host_migrations", "offline_conversions", "crashes", "disconnects",
            "disc_mix", "region_mix", "mod_set_mix", "chat", "voice", "pings");
    private final Storage storage;
    private final long retention;
    private final Map<String, Admin.Member> previous = new HashMap<>();
    private final Map<Key, Series> batch = new LinkedHashMap<>();
    private long rolled = -1;

    Analytics(Storage storage) {
        this.storage = storage;
        int days = Environment.getInt("TELEMETRY_RETENTION_DAYS", 90);
        if (days < 1 || days > 3650) throw new IllegalArgumentException("Invalid telemetry retention.");

        retention = days * DAY;
    }

    void sample(Admin.Snapshot snapshot, long now) {
        long minute = now / MINUTE * MINUTE;
        Map<String, Admin.Member> current = new HashMap<>();
        Map<String, Integer> groups = new HashMap<>();
        Set<Long> accounts = new HashSet<>();
        batch.clear();
        storage.sql.transaction(sql -> {
            for (Admin.Server server : snapshot.servers()) {
                Map<String, Admin.Room> rooms = new HashMap<>();
                for (Admin.Room room : Dashboard.rooms(server)) rooms.put(room.code(), room);

                for (Admin.Member member : Dashboard.members(server)) {
                    if (member.away()) continue;

                    String key = snapshot.boot() + "-" + server.id() + "-" + member.session();
                    current.put(key, member);
                    Admin.Room room = rooms.get(member.room());
                    String game = room == null ? "LOBBY" : room.game();
                    groups.merge("game:" + game, 1, Integer::sum);
                    groups.merge("region:" + server.region(), 1, Integer::sum);
                    groups.merge("disc:" + member.disc().name(), 1, Integer::sum);
                    network(member, previous.get(key), server.region(), game);
                    if (member.account() > 0) {
                        accounts.add(member.account());
                        activity(sql, member, now);
                    }
                }
            }
            int hubOnly = 0;
            for (Admin.Member login : snapshot.logins()) {
                if (accounts.add(login.account())) {
                    activity(sql, login, now);
                    groups.merge("game:LOBBY", 1, Integer::sum);
                    groups.merge("disc:" + login.disc().name(), 1, Integer::sum);
                    groups.merge("region:HUB", 1, Integer::sum);
                    hubOnly++;
                }
            }
            for (String metric : List.of("concurrency", "peak_players")) {
                add(metric, "all", "ALL", current.size() + hubOnly, 1);
                groups.forEach((key, count) -> {
                    int separator = key.indexOf(':');
                    add(metric, key.substring(0, separator), key.substring(separator + 1), count, 1);
                });
            }
            for (Admin.Entry entry : snapshot.events()) {
                event(sql, snapshot.boot() + "/" + entry.server(), entry.server(), entry.event(), now);
                // Completed games arrive even when both state changes preceded this poll.
                if (entry.event().match() != null) finish(sql, snapshot, entry, now);
            }
            if (!snapshot.events().isEmpty()) sql.update("UPDATE telemetry_cursor SET boot = ?, last_seq = ? WHERE id = 1",
                    snapshot.boot(), snapshot.events().getLast().sequence());

            flush(sql, minute);
            if (minute != rolled) rollup(sql, minute, retention);
        });
        rolled = minute;
        previous.clear();
        previous.putAll(current);
    }

    /**
     * Convert cumulative counters into traffic since the previous sample.
     * @param member Current observation.
     * @param prior Previous observation for this session, if available.
     * @param region Server region.
     * @param game Game family or lobby.
     */

    private void network(Admin.Member member, Admin.Member prior, String region, String game) {
        if (member.rtt() >= 0) observe("rtt", "region", region, member.rtt(), 1);

        long udp = Math.max(0, member.udpSends() - (prior == null ? 0 : prior.udpSends()));
        long fallback = Math.max(0, member.tcpFallback() - (prior == null ? 0 : prior.tcpFallback()));
        if (udp + fallback > 0) observe("udp_fallback_rate", "region", region, fallback, udp + fallback);

        observe("disc_mix", "disc", member.disc().name(), 1, 1);
        observe("region_mix", "region", region, 1, 1);
        observe("mod_set_mix", "mod_set", member.modSet(), 1, 1);
        observe("voice", "game", game, Math.max(0, member.voice() - (prior == null ? 0 : prior.voice())), 1);
        observe("chat", "game", game, Math.max(0, member.chat() - (prior == null ? 0 : prior.chat())), 1);
        observe("pings", "game", game, Math.max(0, member.pings() - (prior == null ? 0 : prior.pings())), 1);
    }

    /**
     * Count each account once per active UTC day.
     * @param sql Sample transaction.
     * @param member Authenticated session.
     * @param now Observation time in milliseconds.
     */

    private void activity(Sql sql, Admin.Member member, long now) {
        long day = now / DAY * DAY;
        long id = member.account();
        String disc = member.disc().name();
        String version = member.version();
        String mods = member.modSet();
        Long existing = sql.queryOne("SELECT last_seen FROM player_activity WHERE account_id = ? AND day_start = ? AND disc = ? AND version = ? AND mods = ?",
                row -> row.getLong(1), id, day, disc, version, mods);
        if (existing != null) {
            // Limit write amplification on long-lived sessions.
            if (now - existing >= MINUTE) sql.update("""
                    UPDATE player_activity SET last_seen = ? WHERE account_id = ? AND day_start = ? AND disc = ? AND version = ? AND mods = ?
                    """, now, id, day, disc, version, mods);
            return;
        }

        long last = sql.queryOne("SELECT COALESCE(MAX(day_start), -1) FROM player_activity WHERE account_id = ?", row -> row.getLong(1), id);
        if (last != day) {
            // Count each account on its first observation of the UTC day.
            add(last < 0 ? "new_players" : "returning_players", "all", "ALL", 1, 1);
            add("retention", "all", "ALL", last == day - DAY ? 1 : 0, 1);
        }
        sql.update("INSERT INTO player_activity VALUES (?, ?, ?, ?, ?, ?, ?)", id, day, disc, version, mods, now, now);
    }

    /**
     * Preserve evidence and accumulate its metric contributions.
     * @param sql Sample transaction.
     * @param registration Hub boot and server id.
     * @param server Registration id.
     * @param event Region or hub event.
     * @param now Ingestion time in milliseconds.
     */

    private void event(Sql sql, String registration, int server, Admin.Event event, long now) {
        // A region clock cannot put evidence outside its retention window.
        long time = Math.clamp(event.time(), now - MINUTE, now);
        persist(sql, registration, server, event, time);
        switch (event.type()) {
            case REFUSAL, MOD_REFUSAL -> {
                observe("refusals", "reason", event.reason(), event.count(), 1);
                add("refusals", "channel", event.channel(), event.count(), 1);
                if (event.account() == 0) return;

                long count = sql.queryOne("""
                        SELECT COALESCE(SUM(amount), 0) FROM telemetry_events WHERE registration = ? AND account_id = ? AND happened >= ? AND event_type = 'REFUSAL'
                        """, row -> row.getLong(1), registration, event.account(), now - 5 * MINUTE);
                // Emit only on crossing the threshold in a five-minute window.
                if (count >= 5 && count - event.count() < 5)
                    persist(sql, registration, server, new Admin.Event(Admin.Kind.SUSPICIOUS, event.room(), event.account(), event.session(), "REPEATED_REFUSALS",
                            event.channel(), count, 0, time), time);
            }
            case INTEGRITY -> {
                // Missing and split votes carry no individual verdict.
                if (event.reason().equals("MISMATCH")) observe("integrity_failures", "reason", event.reason(), event.count(), 1);
            }
            case HOST_MIGRATION -> observe("host_migrations", "reason", event.reason(), event.count(), 1);
            case OFFLINE_CONVERSION -> observe("offline_conversions", "reason", event.reason(), event.count(), 1);
            case DISCONNECT -> observe("disconnects", "reason", event.reason(), event.count(), 1);
            case CRASH -> observe("crashes", "reason", event.reason(), event.count(), 1);
            default -> {
                // Lifecycle events remain available in room timelines.
            }
        }
    }

    /**
     * Store a single event without message contents.
     * @param sql Sample transaction.
     * @param registration Hub boot and server id.
     * @param server Registration id.
     * @param event Attributed outcome.
     * @param time Bounded event time in milliseconds.
     */

    private void persist(Sql sql, String registration, int server, Admin.Event event, long time) {
        if (event.match() != null) {
            event.match().players().stream().map(Admin.Participant::account).filter(id -> id > 0).distinct()
                    .forEach(id -> sql.update("INSERT INTO fair_matches VALUES (?, ?, ?)", registration, id, time));
        }
        Evidence evidence = event.evidence();
        sql.update("""
                INSERT INTO telemetry_events(happened, server_id, room, account_id, session_id, event_type, reason, channel, amount, round_no,
                    registration, fair_source, fair_evidence, reporter, report_weight, verdict, result_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, time, server, event.room(), event.account(), event.session(), event.type().name(), event.reason(), event.channel(), event.count(),
                event.round(), registration, FairPlay.source(event), evidence == null ? null : Router.json.toJson(evidence),
                evidence == null ? 0 : evidence.reporter(), FairPlay.weight(sql, registration, evidence, time),
                evidence != null && evidence.mask() != 0 ? "PENDING" : "OBSERVED", event.resultId());
    }

    /**
     * Keep region history independent of the scoreboard protocol.
     * @param sql Sample transaction.
     * @param snapshot Registration details.
     * @param entry Completion event.
     * @param now Ingestion time in milliseconds.
     */

    private void finish(Sql sql, Admin.Snapshot snapshot, Admin.Entry entry, long now) {
        Admin.Server server = snapshot.servers().stream().filter(region -> region.id() == entry.server()).findFirst().orElse(null);
        Admin.Completed match = entry.event().match();
        long ended = Math.clamp(entry.event().time(), now - MINUTE, now);
        sql.update("""
                INSERT INTO match_history(server_id, server_name, region, room, family, map, mode, started, ended, participants)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, entry.server(), server == null ? "" : server.name(), server == null ? "" : server.region(), entry.event().room(), match.game(),
                match.map(), match.mode(), ended - match.durationMillis(), ended, Router.json.toJson(match.players()));
        for (String metric : List.of("matches", "match_length")) {
            long value = metric.equals("matches") ? 1 : match.durationMillis() / 1000;
            observe(metric, "game", match.game(), value, 1);
            add(metric, "map", Integer.toString(match.map()), value, 1);
            add(metric, "mode", Integer.toString(match.mode()), value, 1);
        }
    }

    /**
     * Update both overall and grouped statistics.
     * @param metric Series name.
     * @param dimension Grouping field.
     * @param label Group value.
     * @param value Contribution to the numerator.
     * @param count Weight or denominator.
     */

    private void observe(String metric, String dimension, String label, long value, long count) {
        add(metric, "all", "ALL", value, count);
        add(metric, dimension, label, value, count);
    }

    /**
     * Accumulate before writing once per series per poll.
     * @param metric Series name.
     * @param dimension Grouping field.
     * @param label Group value.
     * @param value Contribution to the numerator.
     * @param count Weight or denominator.
     */

    private void add(String metric, String dimension, String label, long value, long count) {
        Series series = batch.computeIfAbsent(new Key(metric, dimension, label), ignored -> new Series());
        series.total += value;
        series.samples += count;
        series.peak = Math.max(series.peak, value);
    }

    /**
     * Merge the batch into the open UTC minute.
     * @param sql Sample transaction.
     * @param minute UTC bucket start in milliseconds.
     */

    private void flush(Sql sql, long minute) {
        Set<Key> existing = new HashSet<>(sql.queryAll("SELECT metric, dimension, label FROM telemetry_minute WHERE bucket = ?",
                row -> new Key(row.getString(1), row.getString(2), row.getString(3)), minute));
        batch.forEach((key, series) -> {
            if (existing.contains(key)) sql.update("""
                    UPDATE telemetry_minute SET total = total + ?, samples = samples + ?, peak = GREATEST(peak, ?)
                    WHERE bucket = ? AND metric = ? AND dimension = ? AND label = ?
                    """, series.total, series.samples, series.peak, minute, key.metric, key.dimension, key.label);
            else sql.update("INSERT INTO telemetry_minute VALUES (?, ?, ?, ?, ?, ?, ?)", minute, key.metric, key.dimension, key.label,
                        series.total, series.samples, series.peak);
        });
    }

    static void rollup(Sql sql, long now, long retention) {
        long hour = now / HOUR * HOUR;
        // Rebuild both boundary hours after an interrupted or delayed sweep.
        sql.update("DELETE FROM telemetry_hour WHERE bucket >= ?", hour - HOUR);
        sql.update("""
                INSERT INTO telemetry_hour SELECT bucket - MOD(bucket, 3600000), metric, dimension, label, SUM(total), SUM(samples), MAX(peak)
                FROM telemetry_minute WHERE bucket >= ? GROUP BY bucket - MOD(bucket, 3600000), metric, dimension, label
                """, hour - HOUR);
        long cutoff = now - retention;
        sql.update("DELETE FROM telemetry_minute WHERE bucket < ?", cutoff);
        sql.update("DELETE FROM telemetry_hour WHERE bucket < ?", cutoff);
        sql.update("DELETE FROM telemetry_events WHERE happened < ?", cutoff);
        sql.update("DELETE FROM fair_matches WHERE happened < ?", cutoff);
        sql.update("DELETE FROM player_activity WHERE last_seen < ?", cutoff);
    }

    static Object query(Sql sql, Input input) {
        input.query("from", "to", "bucket", "group");
        String metric = input.parts[1].toLowerCase(Locale.ROOT).replace('-', '_');
        if (!metrics.contains(metric)) throw Problem.missing();

        String group = input.get("group").isEmpty() ? "all" : input.get("group");
        if (!Set.of("all", "game", "map", "mode", "region", "disc", "mod_set", "reason", "channel").contains(group)) throw Problem.invalid();

        long width = switch (input.get("bucket")) {
            case "minute", "1m" -> MINUTE;
            case "hour", "1h", "" -> HOUR;
            case "day", "1d" -> DAY;
            default -> throw Problem.invalid();
        };
        long to = input.time("to", System.currentTimeMillis() + 1);
        long from = input.time("from", Math.max(0, to - DAY));
        if (to <= from) throw Problem.invalid();

        // Only fixed identifiers enter the query. All user values are bound.
        String source = width == MINUTE ? "telemetry_minute" : "telemetry_hour";
        String bucket = width == DAY ? "bucket - MOD(bucket, 86400000)" : "bucket";
        // Historical ALL buckets also included missing replies and ties.
        boolean failures = metric.equals("integrity_failures");
        boolean summary = failures && group.equals("all");
        String query = "SELECT " + bucket + ", label, SUM(total), SUM(samples), MAX(peak) FROM " + source
                + " WHERE metric = ? AND dimension = ? AND bucket >= ? AND bucket < ?"
                + (failures ? " AND label = 'MISMATCH'" : "") + " GROUP BY 1, 2 ORDER BY 1, 2 LIMIT ? OFFSET ?";
        return input.slice(sql.queryAll(query, row -> {
            double total = row.getDouble(3);
            long samples = row.getLong(4);
            double value = metric.equals("peak_players") ? row.getDouble(5) : averages.contains(metric) ? total / Math.max(1, samples) : total;
            Map<String, Object> point = new java.util.LinkedHashMap<>(Map.of("time", Dashboard.iso(row.getLong(1)), "group", summary ? "ALL" : row.getString(2), "value", value,
                    "samples", samples));
            String name = Names.group(group, row.getString(2));
            if (name != null) point.put("groupName", name);
            return point;
        }, metric, summary ? "reason" : group, from / width * width, to, input.limit() + 1, input.offset()));
    }

    /** One series is identified independently of its time bucket. */

    private record Key(String metric, String dimension, String label) {}

    /** Preserve denominators for weighted aggregation. */

    private static final class Series {
        long total;
        long samples;
        long peak;
    }
}
