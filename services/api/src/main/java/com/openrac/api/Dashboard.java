package com.openrac.api;

import com.google.gson.JsonObject;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.handler.codec.http.LastHttpContent;
import io.netty.handler.codec.http.DefaultHttpContent;
import io.netty.buffer.Unpooled;

import com.openrac.hub.admin.Policies;
import com.openrac.hub.database.Sql;
import com.openrac.net.MenuSchema;
import com.openrac.net.packets.model.Admin;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Read models shared by live HTTP requests, historical sampling and SSE. */

final class Dashboard {
    private final HubLink hub;
    private final Storage storage;
    private final Analytics analytics;
    final Pulse pulse = new Pulse(this);
    private final Set<Channel> chat = ConcurrentHashMap.newKeySet();
    private final Map<Channel, String> subscribers = new ConcurrentHashMap<>();
    private final Map<Integer, String> previous = new HashMap<>();
    private final Set<String> down = new HashSet<>();
    private long nextExpiry = Long.MAX_VALUE;
    private volatile Admin.Snapshot current = new Admin.Snapshot("", List.of(), List.of(), List.of());
    private volatile int offline;
    private volatile long heard;
    private volatile boolean dirty = true;
    private long cursor;
    private String boot;

    Dashboard(HubLink hub, Storage storage) {
        this.storage = storage;
        this.hub = hub;
        analytics = new Analytics(storage);
    }

    private long maintenanceAt;
    private long scoresAt;

    /** Each poll advances only past events already recorded. */

    void poll() {
        try {
            long now = System.currentTimeMillis();
            if (now >= maintenanceAt) {
                AdminService.expire(storage.sql, now);
                maintenanceAt = now + 60_000;
                dirty = true;
            }
            // Resume from the last committed event after an API restart.
            if (boot == null) boot = storage.sql.queryOne("SELECT boot, last_seq FROM telemetry_cursor WHERE id = 1", row -> {
                cursor = row.getLong(2);
                return row.getString(1);
            });

            Admin.Snapshot next = hub.snapshot(cursor);
            if (!boot.equals(next.boot())) {
                // A restarted hub has a new event sequence and registration ids.
                if (cursor > 0) next = hub.snapshot(0);

                cursor = 0;
                boot = next.boot();
                dirty = true;
                storage.refresh();
                previous.clear();
                down.clear();
            }
            current = next;
            heard = System.currentTimeMillis();
            if (next.actions() != null) {
                for (Admin.Submission item : next.actions()) {
                    String result = AdminService.accept(storage.sql, item, heard);
                    if (result.equals("OK") && !Set.of(Admin.Operation.REPORT, Admin.Operation.KICK, Admin.Operation.LOCAL_AUDIT).contains(item.action().operation()))
                        dirty = true;
                    hub.execute(new Admin.Command(0, Admin.Action.GAME_RESULT, item.server(), item.action().id(), item.action().session(), result, null));
                }
            }
            if (dirty || heard >= nextExpiry) refreshPolicy();

            Set<Integer> registered = new HashSet<>();
            for (Admin.Server server : next.servers()) {
                String label = server.region() + "/" + server.name() + "/" + server.host() + "/" + server.port();
                registered.add(server.id());
                previous.put(server.id(), label);
                down.remove(label);
            }
            previous.entrySet().removeIf(entry -> {
                if (registered.contains(entry.getKey())) return false;

                if (registered.stream().noneMatch(id -> entry.getValue().equals(previous.get(id))))
                    down.add(entry.getValue());
                return true;
            });
            offline = down.size();
            analytics.sample(next, heard);
            for (Admin.Entry entry : next.events()) {
                cursor = entry.sequence();
                pulse.record(entry.event());
                publish(entry.event().type().name(), Map.of("server", entry.server(), "event", History.event(entry.event())));
            }

            // Refresh reviewed scores only after the event cursor commits.
            if (heard >= scoresAt) {
                scoresAt = heard + 5_000;
                for (Admin.Server server : next.servers()) {
                    // Unmanaged registrations cannot request an account's trust history.
                    if (server.official() && (server.capabilities() & Admin.TRUST_SCORES) != 0)
                        FairPlay.publish(storage.sql, hub, next.boot(), server, heard);
                }
            }
        } catch (RuntimeException failure) {
            if (heard != 0) com.openrac.utils.logger.Log.warning("Admin polling interrupted. Check the hub link and database.");
            heard = 0;
            dirty = true;
        }
    }

    /** Coalesce concurrent list downloads into the next dashboard poll. */

    synchronized void policyChanged() {
        dirty = true;
    }

    synchronized void refreshPolicy() {
        dirty = true;
        try {
            Admin.Command[] command = new Admin.Command[1];
            storage.sql.transaction(tx -> {
                // Keep exceptions, issuer pins and local decisions in one revision.
                Operators.lock(tx);
                command[0] = Policies.command(tx, storage.memory());
                // Refresh rosters on the first poll after an appointment ends.
                nextExpiry = command[0].policy().grants().stream().mapToLong(Admin.Grant::expires).filter(end -> end > 0).min().orElse(Long.MAX_VALUE);
            });
            dirty = !"OK".equals(hub.execute(command[0]));
        } catch (RuntimeException offline) {
            // Committed decisions will be retried by the next successful poll.
            heard = 0;
        }
    }

    /** Counts and connected accounts must come from one registration snapshot. */

    List<Admin.Server> registrations() {
        return current.servers();
    }

    boolean online() {
        return heard > System.currentTimeMillis() - 15_000;
    }

    /** Only subscribe to messages after separate authorization. */

    void subscribe(Channel channel, String authorization, boolean messages) {
        subscribers.put(channel, authorization);
        if (messages) chat.add(channel);

        channel.closeFuture().addListener(ignored -> {
            subscribers.remove(channel);
            chat.remove(channel);
            pulse.update();
        });
        send(channel, "READY", "{}");
        pulse.update();
    }

    void heartbeat(Router router) {
        subscribers.forEach((channel, authorization) -> {
            // Keeping a dashboard open must not extend the idle deadline.
            if (router.active(authorization, chat.contains(channel))) send(channel, "HEARTBEAT", "{}");
            else {
                subscribers.remove(channel);
                chat.remove(channel);
                send(channel, "EXPIRED", "{}");
                channel.writeAndFlush(LastHttpContent.EMPTY_LAST_CONTENT).addListener(ChannelFutureListener.CLOSE);
            }
        });
    }

    boolean watching() {
        return !subscribers.isEmpty();
    }

    boolean watchingChat() {
        return !chat.isEmpty();
    }

    /** Never pass chat through the persisted telemetry path. */

    void chat(LiveFeed.Line line) {
        if (chat.isEmpty()) return;

        String body = Router.json.toJson(line);
        chat.forEach(channel -> send(channel, "CHAT", body));
    }

    /** A stream update reads the current snapshot without touching the login deadline. */

    void pulse(Pulse.Reading reading) {
        Admin.Snapshot snapshot = current;
        publish("PULSE", Map.of("traffic", reading, "online", online(), "players", players(snapshot), "games", games(snapshot),
                "servers", snapshot.servers().size()));
    }

    String metrics() {
        Admin.Snapshot snapshot = current;
        return pulse.prometheus(players(snapshot), games(snapshot), online());
    }

    private static int games(Admin.Snapshot snapshot) {
        return snapshot.servers().stream().mapToInt(server -> rooms(server).size()).sum();
    }

    private static int players(Admin.Snapshot snapshot) {
        Set<Long> seen = new HashSet<>();
        int count = 0;
        for (Admin.Server server : snapshot.servers()) {
            for (Admin.Member member : members(server)) {
                if (member.away()) continue;

                count++;
                seen.add(member.account());
            }
        }
        for (Admin.Member login : snapshot.logins()) if (seen.add(login.account())) count++;
        return count;
    }

    void action(Input input) {
        publish("ADMIN_ACTION", Map.of("action", input.action, "target", input.target));
    }

    /**
     * Encode a single event for all current subscribers.
     * @param event Wire event name.
     * @param body Projection without private addresses.
     */

    private void publish(String event, Object body) {
        if (subscribers.isEmpty()) return;

        String data = Router.json.toJson(body);
        subscribers.keySet().forEach(channel -> send(channel, event, data));
    }

    /**
     * Write one event without queuing behind a stalled reader.
     * @param channel Subscriber connection.
     * @param event Wire event name.
     * @param data Single line of JSON.
     */

    private void send(Channel channel, String event, String data) {
        if (!channel.isWritable()) {
            channel.close();
            return;
        }
        String frame = "event: " + event + "\ndata: " + data + "\n\n";
        channel.writeAndFlush(new DefaultHttpContent(Unpooled.copiedBuffer(frame, StandardCharsets.UTF_8)));
    }

    /**
     * @param input Authenticated server query.
     * @param role Panel role.
     * @return Revalidated client descriptions for this registration only.
     */

    Object menus(Input input, Role role) {
        role.require(Role.Permission.READ);
        String lifetime = current.boot();
        Admin.Server server = server(Input.id(input.target));
        // Older registrations do not publish descriptions.
        if ((server.capabilities() & Admin.UI_DESCRIPTIONS) == 0)
            return Map.of("server", server.id(), "state", "UNSUPPORTED", "items", List.of(), "truncated", false);

        Admin.Menus menus = hub.menus(new Admin.MenuRequest(lifetime, server.id()));
        // The registration may have disconnected between snapshot and lookup.
        if (menus.items() == null) throw Problem.unavailable();

        return Map.of("server", server.id(), "state", "AVAILABLE", "items", menus.items().stream().map(Dashboard::menu).toList(),
                "truncated", menus.truncated());
    }

    /**
     * @param menu Untrusted public file projection.
     * @return An invalid marker unless the native grammar and revision agree.
     */

    private static Object menu(Admin.Menu menu) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("family", menu.family());
        result.put("source", menu.source());
        result.put("revision", menu.revision());
        result.put("validation", "INVALID");
        // Never reflect rejected files or private notice dictionaries.
        if (!"VALID".equals(menu.validation())) return result;

        try {
            JsonObject client = MenuSchema.parse(menu.json());
            // The packet revision and description must refer to one menu.
            if (MenuSchema.validate(client) == menu.revision()) {
                result.put("validation", "VALID");
                result.put("description", client);
            }
        } catch (java.io.IOException | RuntimeException invalid) {
            // One malformed entry must not hide other games.
            return result;
        }
        return result;
    }

    Object command(Input input, Auth.Principal actor, com.openrac.hub.database.Sql tx) {
        Role role = actor.role();
        role.require(Role.Permission.valueOf(input.action));
        Admin.Action action = input.action.equals("CLOSE_ROOM") ? Admin.Action.CLOSE : Admin.Action.valueOf(input.action);
        String[] address = input.parts[1].split("-", -1);
        boolean room = action == Admin.Action.KICK || action == Admin.Action.CLOSE;
        if (address.length != (room ? 2 : 1) || room && !address[1].matches("[A-Z0-9]{6}")) throw Problem.invalid();

        long server = Input.id(address[0]);
        if (server > Integer.MAX_VALUE) throw Problem.invalid();

        int session = 0;
        Admin.Notice notice = null;
        if (action == Admin.Action.NOTICE) {
            notice = notice(input);
            input.reason = notice.kind().name() + (notice.action().isEmpty() ? "" : " " + notice.action());
        } else {
            input.fields("reason");
            input.reason = room ? input.text("reason", 512) : input.optional("reason", "", 512);
        }
        Admin.Server region = server((int) server);
        Operators.policy(tx, actor.id()).require(Admin.scope(region));
        if ((region.capabilities() & Admin.ACTIONS) == 0) throw new Problem(409, "ACTIONS_DISABLED", "This server does not accept actions.");

        if (action == Admin.Action.KICK) {
            String account = input.parts[3];
            input.target = account;
            // Resolve guests by explicit session handle, never account zero.
            Admin.Member subject = members(region).stream().filter(member -> member.room().equals(address[1]) && handle(member).equals(account))
                    .findFirst().orElseThrow(Problem::missing);
            AdminService.target(tx, actor, subject.account(), Admin.scope(region));
            session = subject.session();
        }
        // Older regions read only the original message field.
        String message = notice == null ? "" : notice.text();
        String result = hub.execute(new Admin.Command(0, action, region.id(), room ? address[1] : "", session, message, null, null, notice));
        if (!result.equals("OK")) throw new Problem(result.endsWith("NOT_FOUND") ? 404 : 409, result, "The server did not confirm this action.");

        return Map.of("ok", true);
    }

    /**
     * @param input Strict notice or legacy message body.
     * @return A validated display notice.
     */

    private static Admin.Notice notice(Input input) {
        // Java string length can use two units per character.
        int units = 2 * com.openrac.net.NetworkConstants.NOTICE_CHARACTERS;
        try {
            // Keep existing panel deployments working during rollout.
            if (input.body.has("message")) {
                input.fields("message");
                return new Admin.Notice(Admin.NoticeKind.INFO, input.text("message", units), "");
            }
            input.fields("kind", "text", "action");
            String action = input.body.has("action") ? input.text("action", 31) : "";
            return new Admin.Notice(Admin.NoticeKind.valueOf(input.text("kind", 16)), input.text("text", units), action);
        } catch (IllegalArgumentException invalid) {
            throw Problem.invalid();
        }
    }

    /**
     * @param id Hub registration id.
     * @return A current registration while the hub is reachable.
     */

    private Admin.Server server(long id) {
        if (id > Integer.MAX_VALUE) throw Problem.invalid();
        if (!online()) throw Problem.unavailable();

        return current.servers().stream().filter(server -> server.id() == id).findFirst().orElseThrow(Problem::missing);
    }

    static List<Admin.Member> members(Admin.Server server) {
        return server.report() == null ? List.of() : server.report().sessions();
    }

    static List<Admin.Room> rooms(Admin.Server server) {
        return server.report() == null ? List.of() : server.report().rooms();
    }

    static String iso(long millis) {
        return Instant.ofEpochMilli(millis).toString();
    }

    /**
     * @param member Reported player or guest.
     * @return The stable kick target within this room.
     */

    /** @return A registration's name, or its region and id when it left the name empty. */

    static String label(Admin.Server server) {
        return server.name().isBlank() ? server.region() + " " + server.id() : server.name().strip();
    }

    /** @return The name of a registered server, or "Server id" once it is gone. */

    String serverName(int id) {
        for (Admin.Server server : current.servers()) if (server.id() == id) return label(server);

        return "Server " + id;
    }

    private static String handle(Admin.Member member) {
        return member.account() == 0 ? "guest-" + member.session() : Long.toString(member.account());
    }

    Object read(Input input, Sql sql) {
        Admin.Snapshot snapshot = current;
        if (input.action.equals("OVERVIEW")) return overview(snapshot, sql);
        if (!online()) throw Problem.unavailable();

        return switch (input.action) {
            case "SERVERS" -> input.page(snapshot.servers().stream().map(this::describe).toList());
            case "SERVER" -> describe(server(Input.id(input.target)));
            case "SESSIONS" -> input.page(sessions(0));
            case "ROOMS", "ROOM" -> roomList(input, sql, snapshot);
            default -> throw Problem.missing();
        };
    }

    /**
     * @param input Room id and filters.
     * @param sql Request transaction.
     * @param snapshot Consistent registration snapshot.
     * @return One room with its timeline or a filtered page.
     */

    private Object roomList(Input input, Sql sql, Admin.Snapshot snapshot) {
        input.query("server", "state");
        String state = input.get("state");
        if (!Set.of("", "STAGING", "STARTED").contains(state)) throw Problem.invalid();

        long filter = input.get("server").isEmpty() ? 0 : Input.id(input.get("server"));
        List<Object> list = new ArrayList<>();
        for (Admin.Server region : snapshot.servers()) {
            if (filter != 0 && filter != region.id()) continue;

            for (Admin.Room room : rooms(region)) {
                String id = region.id() + "-" + room.code();
                if (!input.target.isEmpty() && !input.target.equals(id) || !state.isEmpty() && !state.equals(room.state().name())) continue;

                Map<String, Object> dto = new LinkedHashMap<>();
                dto.put("id", id);
                dto.put("adminActions", (region.capabilities() & Admin.ACTIONS) != 0);
                dto.put("server", region.id());
                dto.put("code", room.code());
                dto.put("state", room.state());
                dto.put("name", room.description().isBlank() ? "Room " + room.code() : room.description().strip());
                dto.put("serverName", label(region));
                dto.put("game", room.game());
                dto.put("map", room.map());
                dto.put("mode", room.mode());
                Names.describe(dto, room.game(), room.map(), room.mode());
                dto.put("host", room.host());
                members(region).stream().filter(member -> member.room().equals(room.code()) && member.session() == room.host()).findFirst()
                        .ifPresent(host -> dto.put("hostName", host.name()));
                dto.put("generation", room.generation());
                dto.put("since", iso(room.since()));
                dto.put("settings", Map.of("capacity", room.capacity(), "description", room.description(), "advert", room.advert()));
                dto.put("members", members(region).stream().filter(member -> member.room().equals(room.code())).map(member -> member(region.id(), member)).toList());
                if (input.action.equals("ROOM")) {
                    dto.put("timeline", History.events(sql, region.id(), room.code(), room.since(), Long.MAX_VALUE));
                    return dto;
                }
                list.add(dto);
            }
        }
        if (input.action.equals("ROOM")) throw Problem.missing();

        return input.page(list);
    }

    List<Map<String, Object>> sessions(long id) {
        List<Map<String, Object>> sessions = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (Admin.Server region : current.servers()) {
            for (Admin.Member member : members(region)) {
                if (member.away() || id != 0 && member.account() != id) continue;

                sessions.add(member(region.id(), member));
                seen.add(member.account());
            }
        }
        for (Admin.Member member : current.logins())
            if (seen.add(member.account()) && (id == 0 || id == member.account())) sessions.add(member(0, member));

        return sessions;
    }

    /**
     * @param server Registration id or zero at the hub.
     * @param member Reported session.
     * @return Player activity for a room, profile or live session.
     */

    private Map<String, Object> member(int server, Admin.Member member) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("server", server);
        dto.put("session", member.session());
        dto.put("account", member.account());
        dto.put("handle", handle(member));
        dto.put("name", member.name());
        dto.put("ip", member.ip());
        dto.put("playerKey", member.playerKey());
        dto.put("disc", member.disc());
        dto.put("discName", Names.disc(member.disc().name()));
        dto.put("version", member.version());
        dto.put("build", member.build());
        dto.put("modSet", member.modSet());
        dto.put("modSetName", Names.modSet(member.modSet()));
        if (server != 0) {
            dto.put("serverName", serverName(server));
            for (Admin.Server region : current.servers()) {
                if (region.id() != server) continue;

                pulse.card(dto, member, region);
                dto.put("scope", Admin.scope(region));
                dto.put("adminActions", (region.capabilities() & Admin.ACTIONS) != 0);
                break;
            }
        }
        dto.put("since", iso(member.since()));
        if (!member.room().isEmpty()) {
            dto.put("room", server + "-" + member.room());
            dto.put("roomSince", iso(member.roomSince()));
        }
        dto.put("rtt", member.rtt());
        dto.put("jitter", member.jitter());
        dto.put("udp", member.udp());
        dto.put("udpSends", member.udpSends());
        dto.put("tcpFallback", member.tcpFallback());
        dto.put("sends", member.sends());
        dto.put("received", member.received());
        dto.put("drops", member.drops());
        dto.put("integrity", member.integrity());
        dto.put("voice", member.voice());
        dto.put("chat", member.chat());
        dto.put("pings", member.pings());
        dto.put("away", member.away());
        return dto;
    }

    /**
     * @param server One hub registration.
     * @return Registration and current network distribution.
     */

    private Object describe(Admin.Server server) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("id", server.id());
        dto.put("name", server.name());
        dto.put("region", server.region());
        dto.put("host", server.host());
        dto.put("port", server.port());
        dto.put("version", server.version());
        dto.put("capabilities", server.capabilities());
        dto.put("official", server.official());
        dto.put("scope", Admin.scope(server));
        dto.put("adminActions", (server.capabilities() & Admin.ACTIONS) != 0);
        dto.put("players", server.players());
        dto.put("rooms", server.rooms());
        if (server.report() != null) {
            dto.put("lastReport", iso(server.lastReport()));
            dto.put("uptime", server.report().uptime());
            dto.put("load", server.report().load());
            dto.put("draining", server.report().draining());
        }
        Map<String, Long> drops = new HashMap<>();
        List<Integer> samples = new ArrayList<>();
        long fallback = 0;
        long udp = 0;
        for (Admin.Member member : members(server)) {
            if (member.rtt() >= 0) samples.add(member.rtt());
            member.drops().forEach((reason, count) -> drops.merge(reason, count, Long::sum));
            fallback += member.tcpFallback();
            udp += member.udpSends();
        }
        Collections.sort(samples);
        dto.put("rtt", Map.of("samples", samples.size(), "p50", percentile(samples, 50), "p95", percentile(samples, 95), "p99", percentile(samples, 99)));
        dto.put("udpSends", udp);
        dto.put("tcpFallback", fallback);
        dto.put("fallbackRate", fallback / Math.max(1.0, (double) fallback + udp));
        dto.put("refusals", drops);
        return dto;
    }

    /**
     * @param samples Sorted nonnegative observations.
     * @param percentile Requested percentage.
     * @return Nearest rank in milliseconds or minus one without samples.
     */

    private int percentile(List<Integer> samples, int percentile) {
        return samples.isEmpty() ? -1 : samples.get((samples.size() * percentile - 1) / 100);
    }

    /**
     * @param snapshot Last hub poll.
     * @param sql Request transaction.
     * @return Concurrent population and recent operational alerts.
     */

    private static Map<String, String> named(Set<String> codes, java.util.function.Function<String, String> name) {
        Map<String, String> names = new HashMap<>();
        codes.forEach(code -> names.put(code, name.apply(code)));
        return names;
    }

    private Object overview(Admin.Snapshot snapshot, Sql sql) {
        Map<String, Integer> games = new HashMap<>();
        Map<String, Integer> discs = new HashMap<>();
        Map<String, Integer> states = new HashMap<>();
        Set<Long> seen = new HashSet<>();
        List<String> alerts = new ArrayList<>();
        if (!online()) alerts.add("HUB_DOWN");
        if (dirty) alerts.add("POLICY_PENDING");
        if (offline > 0) alerts.add("SERVER_DOWN");

        for (Admin.Server region : snapshot.servers()) {
            Map<String, String> families = new HashMap<>();
            for (Admin.Room room : rooms(region)) {
                states.merge(room.state().name(), 1, Integer::sum);
                families.put(room.code(), room.game());
            }
            for (Admin.Member member : members(region)) {
                if (member.away()) continue;

                seen.add(member.account());
                games.merge(families.getOrDefault(member.room(), "LOBBY"), 1, Integer::sum);
                discs.merge(member.disc().name(), 1, Integer::sum);
            }
            if (region.lastReport() < System.currentTimeMillis() - 30_000) alerts.add("STALE_REPORT_" + region.id());
        }
        for (Admin.Member member : snapshot.logins()) {
            if (!seen.add(member.account())) continue;

            games.merge("LOBBY", 1, Integer::sum);
            discs.merge(member.disc().name(), 1, Integer::sum);
        }
        long errors = sql.queryOne("""
                SELECT COALESCE(SUM(amount), 0) FROM telemetry_events WHERE happened >= ? AND
                (event_type IN ('REFUSAL', 'MOD_REFUSAL', 'CRASH') OR (event_type = 'INTEGRITY' AND reason = 'MISMATCH'))
                """, row -> row.getLong(1), System.currentTimeMillis() - 300_000);
        if (errors > 0) alerts.add("RECENT_ERRORS");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("playersOnline", games.values().stream().mapToInt(Integer::intValue).sum());
        result.put("playersByGame", games);
        result.put("playersByDisc", discs);
        result.put("names", Map.of("games", named(games.keySet(), Names::game), "discs", named(discs.keySet(), Names::disc)));
        result.put("roomsByState", states);
        result.put("matchesInProgress", states.getOrDefault("STARTED", 0));
        result.put("serversUp", snapshot.servers().size());
        result.put("serversDown", offline);
        result.put("hub", online() ? "UP" : "DOWN");
        result.put("errorsPerMinute", errors / 5.0);
        result.put("alerts", alerts);
        return result;
    }
}
