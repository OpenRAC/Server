package com.openrac.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import com.openrac.hub.database.Sql;
import com.openrac.hub.stats.MemoryStatsStore;
import com.openrac.hub.stats.StatsController;
import com.openrac.identity.PlayerKeys;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.GameResult;

import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Projects only public player identity records and non-credential account fields. */

final class History {
    private final Sql sql;
    private final boolean memory;
    private final Dashboard live;

    History(Sql sql, boolean memory, Dashboard live) {
        this.sql = sql;
        this.memory = memory;
        this.live = live;
    }

    Object query(Input input) {
        return switch (input.action) {
            case "PLAYERS" -> players(input);
            case "PLAYER" -> profile(Input.id(input.target));
            case "FAIRPLAY" -> fairplay(input);
            case "MATCH", "MATCHES" -> matches(input);
            default -> throw Problem.missing();
        };
    }

    /**
     * @param input Search term and page.
     * @return Accounts matching name, id, key or fingerprint.
     */

    private Object players(Input input) {
        input.query("q");
        String term = input.get("q").toLowerCase(Locale.ROOT);
        String lookup = """
                SELECT id, name, player_key, created_at, last_login FROM accounts
                WHERE position(? IN lower(name)) > 0 OR CAST(id AS VARCHAR) = ? OR position(? IN player_key) = 1
                """;
        if (memory) {
            List<Map<String, Object>> players = sql.queryAll("SELECT id, name, player_key, created_at, last_login FROM accounts ORDER BY id", this::account);
            return input.page(players.stream().filter(row -> row.get("username").toString().toLowerCase(Locale.ROOT).contains(term)
                    || row.get("id").toString().equals(term) || row.getOrDefault("playerKey", "").toString().startsWith(term)
                    || row.getOrDefault("fingerprint", "").toString().startsWith(term)).toList());
        }
        return input.slice(sql.queryAll(lookup + " OR position(? IN encode(sha256(convert_to(player_key, 'UTF8')), 'hex')) = 1 ORDER BY id LIMIT ? OFFSET ?",
                this::account, term, term, term, term, input.limit() + 1, input.offset()));
    }

    /**
     * @param row Account projection.
     * @return Public identity fields without login credentials.
     */

    private Map<String, Object> account(ResultSet row) throws SQLException {
        Map<String, Object> account = new LinkedHashMap<>();
        account.put("id", row.getLong(1));
        account.put("username", row.getString(2));
        String root = row.getString(3);
        if (root != null) {
            account.put("playerKey", root);
            account.put("fingerprint", PlayerKeys.hash(root));
        }
        account.put("created", row.getTimestamp(4).toInstant().toString());
        if (row.getTimestamp(5) != null) account.put("lastSeen", row.getTimestamp(5).toInstant().toString());

        return account;
    }

    /**
     * @param id Hub account id.
     * @return Identity, statistics, activity and moderation records.
     */

    private Object profile(long id) {
        Map<String, Object> profile = sql.queryOne("SELECT id, name, player_key, created_at, last_login FROM accounts WHERE id = ?", this::account, id);
        if (profile == null) throw Problem.missing();

        String root = profile.getOrDefault("playerKey", "").toString();
        List<String> names = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        List<Object> log = new ArrayList<>();
        if (!root.isEmpty()) {
            keys.add(root);
            for (String entry : sql.queryAll("SELECT entry FROM identity_log WHERE position(? IN entry) > 0 ORDER BY sequence_number",
                    row -> row.getString(1), ":openrac-id-v1:" + root + ":")) {
                String[] fields = entry.split(":");
                if (fields.length < 14) continue;

                String action = fields[8];
                if (action.equals("claim") || action.equals("migrate"))
                    names.add(new String(HexFormat.of().parseHex(fields[10]), StandardCharsets.US_ASCII));
                if (Set.of("start", "link", "recover").contains(action)) keys.add(fields[10]);

                log.add(Map.of("sequence", Long.parseLong(fields[1]), "time", Dashboard.iso(Long.parseLong(fields[3]) * 1000),
                        "action", action.toUpperCase(Locale.ROOT), "author", fields[9]));
            }
        }
        if (!names.contains(profile.get("username").toString())) names.add(profile.get("username").toString());

        profile.put("names", names);
        profile.put("playerKeys", keys);
        profile.put("identityLog", log);
        List<Map<String, Object>> activity = sql.queryAll("""
                SELECT disc, version, mods, first_seen, last_seen FROM player_activity WHERE account_id = ? ORDER BY last_seen DESC LIMIT 100
                """, row -> Map.of("disc", row.getString(1), "discName", Names.disc(row.getString(1)), "version", row.getString(2), "modSet", row.getString(3),
                "modSetName", Names.modSet(row.getString(3)),
                "firstSeen", Dashboard.iso(row.getLong(4)), "lastSeen", Dashboard.iso(row.getLong(5))), id);
        if (!activity.isEmpty()) profile.put("lastSeen", activity.getFirst().get("lastSeen"));
        profile.put("activity", activity);
        profile.put("sessions", live.sessions(id));
        profile.put("notes", sql.queryAll("SELECT actor, issued, note FROM player_notes WHERE account_id = ? ORDER BY id DESC LIMIT 100",
                row -> Map.of("actor", row.getLong(1), "time", Dashboard.iso(row.getLong(2)), "note", row.getString(3)), id));
        profile.put("bans", sql.queryAll("""
                SELECT * FROM bans WHERE (target = 'ACCOUNT' AND subject = ?) OR (target = 'PLAYER_KEY' AND subject = ?) ORDER BY issued DESC LIMIT 100
                """, Moderation::banRow, Long.toString(id), root));
        profile.put("mutes", sql.queryAll("SELECT * FROM mutes WHERE account_id = ? ORDER BY issued DESC LIMIT 100",
                row -> Map.of("actor", row.getLong("actor"), "expiresAt", Dashboard.iso(row.getLong("expires")), "chat", row.getBoolean("chat"),
                        "voice", row.getBoolean("voice"), "reason", row.getString("reason")), id));
        profile.put("kicks", sql.queryAll("SELECT * FROM admin_audit WHERE target = ? AND action = 'KICK' AND result = 'OK' ORDER BY id DESC LIMIT 100",
                Moderation::auditRow, Long.toString(id)));
        profile.put("fairplay", named(sql.queryAll("""
                SELECT * FROM telemetry_events WHERE account_id = ? AND (event_type IN ('REFUSAL','MOD_REFUSAL','SUSPICIOUS')
                OR (event_type = 'INTEGRITY' AND reason = 'MISMATCH')) ORDER BY id DESC LIMIT 100
                """, History::rowEvent, id)));
                if (memory) {
            MemoryStatsStore store = StatsController.memory();
            profile.put("stats", store.rows(id, false));
            profile.put("ladder", store.rows(id, true));
        } else {
            profile.put("stats", sql.queryAll("SELECT family, games, wins, kills, deaths, score FROM player_stats WHERE account_id = ?",
                    row -> Map.of("game", row.getString(1), "games", row.getInt(2), "wins", row.getInt(3), "kills", row.getInt(4),
                            "deaths", row.getInt(5), "score", row.getLong(6)), id));
            profile.put("ladder", sql.queryAll("SELECT family, ladder_type, stats FROM ladder_stats WHERE account_id = ?",
                    row -> Map.of("game", row.getString(1), "type", row.getInt(2), "stats", row.getArray(3).getArray()), id));
            profile.put("loginHistory", sql.queryAll("SELECT created_at, expires_at FROM sessions WHERE account_id = ? ORDER BY created_at DESC LIMIT 100",
                    row -> Map.of("created", row.getTimestamp(1).toInstant().toString(), "expiresAt", row.getTimestamp(2).toInstant().toString()), id));
        }
        profile.put("stats", withGameNames(profile.get("stats")));
        profile.put("ladder", withGameNames(profile.get("ladder")));
        profile.put("matches", find(new Filter("", -1, -1, 0, System.currentTimeMillis() + 1, "", id), 20));
        return profile;
    }

    /** @return Per-game rows with the game's name next to its family code. */

    private static List<Map<String, Object>> withGameNames(Object rows) {
        List<Map<String, Object>> named = new ArrayList<>();
        for (Object row : (List<?>) rows) {
            Map<String, Object> copy = new LinkedHashMap<>();
            ((Map<?, ?>) row).forEach((key, value) -> copy.put(key.toString(), value));
            copy.put("gameName", Names.game(copy.get("game").toString()));
            named.add(copy);
        }
        return named;
    }

    /**
     * @param input Game, map, mode and UTC range.
     * @return One result or a filtered page from both history sources.
     */

    private Object matches(Input input) {
        input.query("game", "map", "mode", "from", "to");
        Filter filter = new Filter(input.get("game"), number(input.get("map")), number(input.get("mode")), input.time("from", 0),
                input.time("to", System.currentTimeMillis() + 1), input.target, 0);
        if (filter.to <= filter.from || input.offset() > 100_000) throw Problem.invalid();

        List<Map<String, Object>> results = find(filter, input.offset() + input.limit() + 1);
        if (input.target.isEmpty()) return input.page(results);

        return results.stream().findFirst().orElseThrow(Problem::missing);
    }

    /**
     * @param value Optional query value.
     * @return A nonnegative map or mode id, or minus one when absent.
     */

    private int number(String value) {
        if (value.isEmpty()) return -1;
        if (!value.matches("[0-9]{1,9}")) throw Problem.invalid();

        return Integer.parseInt(value);
    }

    /**
     * @param filter Shared criteria for scores and observations.
     * @param limit Maximum rows to merge from each source.
     * @return The most recent matching games in descending time order.
     */

    private List<Map<String, Object>> find(Filter filter, int limit) {
        List<Map<String, Object>> values = new ArrayList<>();
        if (!filter.id.startsWith("live-")) {
            long id = filter.id.isEmpty() ? 0 : Input.id(filter.id);
            if (memory) {
                for (MemoryStatsStore.Played game : StatsController.memory().games()) {
                    GameResult result = game.result();
                    if ((id == 0 || game.id() == id) && filter.matches(result, game.ended()))
                        values.add(score(game.id(), game.ended(), game.region(), game.server(), result));
                }
            } else {
                List<MemoryStatsStore.Played> games = sql.queryAll("""
                        SELECT id, ended_at, region, server, family, name, mode, map, duration_seconds, winning_team FROM games
                        WHERE (? = 0 OR id = ?) AND (? = '' OR family = ?) AND (? = -1 OR map = ?) AND (? = -1 OR mode = ?)
                        AND ended_at >= ? AND ended_at < ? AND (? = 0 OR EXISTS (SELECT 1 FROM game_players p WHERE p.game_id = games.id AND account_id = ?))
                        ORDER BY ended_at DESC LIMIT ?
                        """, row -> new MemoryStatsStore.Played(row.getLong(1), row.getTimestamp(2).getTime(), row.getString(3), row.getString(4),
                        new GameResult(row.getString(5), row.getString(6), row.getInt(7), row.getInt(8), row.getInt(9), row.getInt(10), List.of())),
                        id, id, filter.game, filter.game, filter.map, filter.map, filter.mode, filter.mode, new Timestamp(filter.from),
                        new Timestamp(filter.to), filter.account, filter.account, limit);
                for (MemoryStatsStore.Played game : games) {
                    Map<String, Object> score = score(game.id(), game.ended(), game.region(), game.server(), game.result());
                    score.put("players", sql.queryAll("SELECT account_id, name, team, kills, deaths, score, won FROM game_players WHERE game_id = ? ORDER BY slot",
                            row -> new GameResult.Player(row.getLong(1), row.getString(2), row.getInt(3), row.getInt(4), row.getInt(5), row.getInt(6),
                                    row.getBoolean(7)), game.id()));
                    values.add(score);
                }
            }
        }
        if (filter.id.isEmpty() || filter.id.startsWith("live-")) {
            long id = filter.id.isEmpty() ? 0 : Input.id(filter.id.substring(5));
            List<Map<String, Object>> observations = sql.queryAll("""
                    SELECT * FROM match_history WHERE (? = 0 OR id = ?) AND (? = '' OR family = ?) AND (? = -1 OR map = ?) AND (? = -1 OR mode = ?)
                    AND ended >= ? AND ended < ? AND (? = 0 OR position(? IN participants) > 0) ORDER BY ended DESC LIMIT ?
                    """, this::observed, id, id, filter.game, filter.game, filter.map, filter.map, filter.mode, filter.mode, filter.from, filter.to,
                    filter.account, "\"account\":" + filter.account, limit);
            for (Map<String, Object> observation : observations)
                if (filter.account == 0 || contains((JsonArray) observation.get("players"), filter.account)) values.add(observation);
        }
        values.sort(Comparator.comparing(row -> Instant.parse(row.get("endedAt").toString()), Comparator.reverseOrder()));
        return values.stream().limit(limit).toList();
    }

    /**
     * @param players Participants recorded at match end.
     * @param id Hub account id.
     * @return Whether an exact id matches after the text prefilter.
     */

    private boolean contains(JsonArray players, long id) {
        for (JsonElement player : players) if (player.getAsJsonObject().get("account").getAsLong() == id) return true;

        return false;
    }

    /**
     * @param row Match history row.
     * @return A region completion with events from the same room interval.
     */

    private Map<String, Object> observed(ResultSet row) throws SQLException {
        long start = row.getLong("started");
        long end = row.getLong("ended");
        Map<String, Object> match = new LinkedHashMap<>();
        match.put("id", "live-" + row.getLong("id"));
        match.put("endedAt", Dashboard.iso(end));
        match.put("game", row.getString("family"));
        match.put("map", row.getInt("map"));
        match.put("mode", row.getInt("mode"));
        Names.describe(match, row.getString("family"), row.getInt("map"), row.getInt("mode"));
        match.put("region", row.getString("region"));
        match.put("server", row.getString("server_name"));
        match.put("duration", (end - start) / 1000);
        match.put("players", JsonParser.parseString(row.getString("participants")).getAsJsonArray());
        enrich(match, events(sql, row.getInt("server_id"), row.getString("room"), start, end));
        return match;
    }

    /**
     * @param id Scoreboard id.
     * @param ended End time in milliseconds.
     * @param region Reporting region.
     * @param server Server name.
     * @param result Submitted results.
     * @return The submitted scoreboard with its original hub id.
     */

    private Map<String, Object> score(long id, long ended, String region, String server, GameResult result) {
        Map<String, Object> match = new LinkedHashMap<>();
        match.put("id", Long.toString(id));
        match.put("endedAt", Dashboard.iso(ended));
        match.put("game", result.family());
        match.put("map", result.map());
        match.put("mode", result.mode());
        Names.describe(match, result.family(), result.map(), result.mode());
        match.put("region", region);
        match.put("server", server);
        match.put("name", result.name());
        match.put("winningTeam", result.winningTeam());
        match.put("duration", result.duration());
        match.put("players", result.players());
        enrich(match, List.of());
        return match;
    }

    /**
     * Attach only evidence attributable to this match.
     * @param match Match response under construction.
     * @param events Related room events.
     */

    private void enrich(Map<String, Object> match, List<Map<String, Object>> events) {
        List<Map<String, Object>> integrity = events.stream().filter(event -> event.get("type").equals("INTEGRITY")).toList();
        match.put("integrityRounds", integrity);
        // An incomplete ballot proves neither success nor disagreement.
        boolean passed = !integrity.isEmpty() && integrity.stream().allMatch(e -> e.get("reason").equals("PASS"));
        boolean failed = integrity.stream().anyMatch(e -> e.get("reason").equals("MISMATCH"));
        match.put("integrity", failed ? "FAILED" : passed ? "PASS" : "UNKNOWN");
        match.put("disconnects", events.stream().filter(e -> e.get("type").equals("DISCONNECT")).toList());
        match.put("hostMigrations", events.stream().filter(e -> e.get("type").equals("HOST_MIGRATION")).toList());
    }

    /**
     * @param input Event category and lower time bound.
     * @return A page of refusals, integrity failures and repeated offences.
     */

    private Object fairplay(Input input) {
        input.query("type", "from");
        String type = input.get("type");
        if (!Set.of("", "REFUSAL", "MOD_REFUSAL", "INTEGRITY", "SUSPICIOUS").contains(type)) throw Problem.invalid();

        return input.slice(named(sql.queryAll("""
                SELECT * FROM telemetry_events WHERE happened >= ? AND (? = '' OR event_type = ?)
                AND (event_type IN ('REFUSAL','MOD_REFUSAL','SUSPICIOUS') OR (event_type = 'INTEGRITY' AND reason = 'MISMATCH'))
                ORDER BY id DESC LIMIT ? OFFSET ?
                """, History::rowEvent, input.time("from", 0), type, type, input.limit() + 1, input.offset())));
    }

    /** @return Events with the name of the server that reported them. */

    private List<Map<String, Object>> named(List<Map<String, Object>> events) {
        events.forEach(event -> event.put("serverName", live.serverName((Integer) event.get("server"))));
        return events;
    }

    static List<Map<String, Object>> events(Sql sql, int server, String room, long from, long to) {
        return sql.queryAll("""
                SELECT * FROM telemetry_events WHERE server_id = ? AND room = ? AND happened BETWEEN ? AND ? ORDER BY id DESC LIMIT 200
                """, History::rowEvent, server, room, from, to);
    }

    /**
     * @param row Telemetry event row.
     * @return A stored event with its origin and durable id.
     */

    static Map<String, Object> rowEvent(ResultSet row) throws SQLException {
        Map<String, Object> value = event(new Admin.Event(Admin.Kind.valueOf(row.getString("event_type")), row.getString("room"), row.getLong("account_id"),
                row.getInt("session_id"), row.getString("reason"), row.getString("channel"), row.getLong("amount"), row.getInt("round_no"), row.getLong("happened")));
        value.put("server", row.getInt("server_id"));
        value.put("id", row.getLong("id"));
        return value;
    }

    static Map<String, Object> event(Admin.Event event) {
        return new LinkedHashMap<>(Map.of("type", event.type().name(), "room", event.room(), "account", event.account(), "session", event.session(),
                "reason", event.reason(), "channel", event.channel(), "count", event.count(), "round", event.round(), "time", Dashboard.iso(event.time())));
    }

    /** The same filters apply to local and PostgreSQL scoreboards. */

    private record Filter(String game, int map, int mode, long from, long to, String id, long account) {
        boolean matches(GameResult result, long ended) {
            return (game.isEmpty() || result.family().equals(game)) && (map == -1 || map == result.map()) && (mode == -1 || mode == result.mode())
                    && ended >= from && ended < to && (account == 0 || result.players().stream().anyMatch(p -> p.accountId() == account));
        }
    }
}
