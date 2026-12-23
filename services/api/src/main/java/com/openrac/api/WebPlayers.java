package com.openrac.api;

import com.openrac.hub.accounts.AccountStore;
import com.openrac.hub.database.Sql;
import com.openrac.identity.PlayerKeys;
import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.Admin.WebClan;
import com.openrac.net.packets.model.Admin.WebOp;
import com.openrac.net.packets.model.Admin.WebReply;
import com.openrac.results.SignedResult;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Player and public projections never serialize an administrative record. */

final class WebPlayers {
    private static final String PLAYERS = """
            SELECT a.id, a.name, a.player_key, a.last_login, p.profile, p.last_seen, p.matches, p.leaderboards, p.bio,
                w.account_id AS password_id, r.role_name, g.expires
            FROM accounts a LEFT JOIN web_profiles p ON p.account_id = a.id
            LEFT JOIN web_credentials w ON w.account_id = a.id LEFT JOIN admin_roles r ON r.account_id = a.id
            LEFT JOIN staff_policy g ON g.account_id = a.id
            """;
    private final WebAuth auth;
    private final Dashboard live;
    private final Input input;
    private final Sql sql;
    private final WebAuth.Session session;
    private final long id;
    private final Map<Long, Player> people = new HashMap<>();
    private final boolean memory;
    private WebReply home;
    private List<WebClan> clans;
    private WebStats stats;

    WebPlayers(WebAuth auth, Dashboard live, boolean memory, Input input, Sql sql, WebAuth.Session session) {
        this.auth = auth;
        this.live = live;
        this.memory = memory;
        this.input = input;
        this.sql = sql;
        this.session = session;
        id = session.account();
    }

    /** Dispatch public pages before loading a private account. */

    Object handle(String route) {
        String[] parts = input.parts;
        if (parts.length == 3 && input.method.equals("GET")) {
            switch (parts[1]) {
                case "leaderboards" -> {
                    return stats().board(input, parts[2]);
                }
                case "players" -> {
                    return profile(named(parts[2]));
                }
                case "matches" -> {
                    return stats().match(parts[2]);
                }
                case "clans" -> {
                    return clan(clans().stream().filter(c -> tag(c).equalsIgnoreCase(parts[2])).findFirst().orElseThrow(Problem::missing));
                }
            }
        }
        if (route.equals("GET /servers")) return servers();

        // Missing public pages cannot fall through to account data.
        if (id == 0) throw Problem.missing();

        Player own = player(id);
        if (own == null) throw Problem.unauthorized();

        if (parts.length == 4 && parts[1].equals("me")) {
            WebOp op = switch (input.method + " " + parts[2]) {
                case "PUT friends" -> WebOp.ACCEPT;
                case "DELETE friends" -> WebOp.REMOVE;
                case "DELETE blocks" -> WebOp.UNBLOCK;
                default -> throw Problem.missing();
            };
            input.fields();
            return social(op, Input.id(parts[3]));
        }

        return switch (route) {
            case "GET /me" -> me(own);
            case "PATCH /me" -> patch(own);
            case "POST /me/name" -> rename(own);
            case "GET /me/stats" -> stats().totals(id);
            case "GET /me/matches" -> stats().history(id, input);
            case "GET /me/friends" -> input.page(friends());
            case "GET /me/blocks" -> input.page(blocks());
            case "GET /me/devices" -> input.page(devices());
            case "GET /me/clan" -> membership();
            case "POST /me/friends" -> {
                input.fields("name");
                yield social(WebOp.INVITE, named(input.text("name", 16)).id);
            }
            case "DELETE /me/clan" -> {
                input.fields();
                yield social(WebOp.LEAVE, 0);
            }
            case "GET /me/sanctions" -> input.page(sanctions(own));
            case "POST /me/appeals" -> appeal(own);
            case "GET /me/export" -> {
                Operators.audit(sql, input.actor, "WEB_EXPORT", input.actor, "", "OK", input.ip);
                yield Map.of("me", me(own), "stats", stats().totals(id), "membership", membership(), "friends", friends(), "blocks", blocks(),
                        "matches", stats().matches(id, Integer.MAX_VALUE), "devices", devices(), "sessions", auth.sessions(sql, session), "sanctions", sanctions(own));
            }
            default -> throw Problem.missing();
        };
    }

    /** Delay scoreboard reads until the caller passes the privacy check. */

    private WebStats stats() {
        if (stats == null) stats = new WebStats(this, sql, memory);

        return stats;
    }

    /** Use current names, including on old scoreboards. */

    private Player read(ResultSet row) throws SQLException {
        String key = row.getString("player_key");
        Timestamp seen = row.getTimestamp("last_login");
        String role = row.getString("role_name");
        long expires = row.getLong("expires");
        // No profile row means the published initial settings.
        Privacy privacy = row.getString("profile") == null ? new Privacy("public", "private", "private", true, "")
                : new Privacy(row.getString("profile"), row.getString("last_seen"), row.getString("matches"), row.getBoolean("leaderboards"), row.getString("bio"));
        Player player = new Player(row.getLong("id"), row.getString("name"), key == null ? "" : key, row.getObject("password_id") != null,
                role == null || expires > 0 && expires <= System.currentTimeMillis() ? "player" : role.toLowerCase(Locale.ROOT),
                seen == null ? "" : seen.toInstant().toString(), privacy);
        people.put(player.id, player);
        return player;
    }

    /** A name lookup never accepts a different player's confusable spelling. */

    private Player named(String name) {
        Player player = sql.queryOne(PLAYERS + " WHERE lower(a.name) = lower(?)", this::read, name);
        if (player == null) throw Problem.missing();

        return player;
    }

    /** Deleted accounts and guests have no web identity. */

    Player player(long account) {
        if (account <= 0) return null;
        if (people.containsKey(account)) return people.get(account);

        return sql.queryOne(PLAYERS + " WHERE a.id = ?", this::read, account);
    }

    /** Board entries are opt-in independently of friends-only pages. */

    List<Player> ranked() {
        return sql.queryAll(PLAYERS + " WHERE p.account_id IS NULL OR (p.profile = 'public' AND p.leaderboards)", this::read);
    }

    /** A pending request never grants friends-only access. */

    private boolean visible(Player player, String setting) {
        return player.id == id || setting.equals("public") || setting.equals("friends") && id > 0 && "accepted".equals(home().friends().get(player.id));
    }

    /** Match participants must allow both their profile and their history. */

    boolean matches(Player player) {
        return player != null && visible(player, player.privacy.profile) && visible(player, player.privacy.matches);
    }

    /** Load directory records for the requested page in bounded batches. */

    private Object servers() {
        int capacity = sql.queryOne("SELECT max_players FROM admin_settings WHERE id = 1", row -> row.getInt(1));
        List<Admin.Server> page = live.registrations().stream().skip(input.offset()).limit(input.limit() + 1L).toList();
        List<Long> accounts = page.stream().flatMap(server -> Dashboard.members(server).stream()).map(Admin.Member::account)
                .filter(account -> account > 0).distinct().toList();
        for (int from = 0; from < accounts.size(); from += 512) {
            List<Long> batch = accounts.subList(from, Math.min(from + 512, accounts.size()));
            String params = String.join(",", Collections.nCopies(batch.size(), "?"));
            sql.queryAll(PLAYERS + " WHERE a.id IN (" + params + ")", this::read, batch.toArray());
        }

        Map<Long, String> tags = new HashMap<>();
        if (!people.isEmpty()) {
            for (WebClan clan : clans())
                for (long member : clan.members()) tags.put(member, clan.tag());
        }
        return input.slice(page.stream().map(server -> Map.of("name", Dashboard.label(server), "region", server.region(),
                "official", server.official(), "players", server.players(), "capacity", capacity, "roster", roster(server, tags))).toList());
    }

    /** Public totals include guests. Only visible directory identities appear in the list. */

    private List<Map<String, Object>> roster(Admin.Server server, Map<Long, String> tags) {
        return Dashboard.members(server).stream().map(Admin.Member::account).distinct().map(people::get)
                .filter(p -> p != null && visible(p, p.privacy.profile) && visible(p, p.privacy.lastSeen))
                .sorted(Comparator.comparing(Player::name, String.CASE_INSENSITIVE_ORDER).thenComparingLong(Player::id))
                .limit(32).map(p -> {
                    Map<String, Object> entry = p.summary();
                    entry.put("role", p.role);
                    entry.put("clanTag", tags.getOrDefault(p.id, ""));
                    return entry;
                }).toList();
    }

    /** Last seen and recent games have independent disclosure rules. */

    private Object profile(Player player) {
        Privacy privacy = player.privacy;
        if (!visible(player, privacy.profile)) throw Problem.missing();

        Map<String, Object> view = player.summary();
        view.put("role", player.role);
        view.put("bio", privacy.bio);
        view.put("stats", stats().totals(player.id));
        if (!player.seen.isEmpty() && visible(player, privacy.lastSeen)) view.put("lastSeen", player.seen);
        if (visible(player, privacy.matches)) view.put("matches", stats().matches(player.id, 10));

        clans().stream().filter(c -> c.members().contains(player.id)).findFirst().ifPresent(c -> view.put("clan", clan(c)));
        return view;
    }

    /** A player can set a password and bind a key in either order. */

    private Object me(Player own) {
        Map<String, Object> result = own.summary();
        List<String> needs = new ArrayList<>();
        if (own.key.isEmpty()) needs.add("bind_key");
        if (!own.password) needs.add("set_password");

        result.put("keyBound", !own.key.isEmpty());
        if (own.key.isEmpty() && own.password) {
            String until = sql.queryOne("""
                    SELECT COALESCE(last_login, created_at) FROM accounts
                    WHERE id = ? AND player_key IS NULL AND password_hash IS NULL
                    """, row -> row.getTimestamp(1).toInstant().plus(AccountStore.RESERVATION).toString(), own.id);
            if (until != null) result.put("nameReservedUntil", until);
        }
        result.put("hasPassword", own.password);
        result.put("needs", needs);
        result.put("role", own.role);
        result.put("privacy", own.privacy);
        result.put("sanctions", sanctions(own).stream().filter(item -> Boolean.TRUE.equals(item.get("active"))).toList());
        return result;
    }

    /** Apply only the supplied settings in the current transaction. */

    private Object patch(Player own) {
        input.action = "WEB_PRIVACY";
        input.fields("profile", "lastSeen", "matches", "leaderboards", "bio");
        if (input.body.isEmpty()) throw Problem.invalid();

        Privacy privacy = own.privacy;
        String profile = input.optional("profile", privacy.profile, 7);
        String seen = input.optional("lastSeen", privacy.lastSeen, 7);
        String matches = input.optional("matches", privacy.matches, 7);
        if (!Set.of("public", "friends", "private").containsAll(List.of(profile, seen, matches))) throw Problem.invalid();

        sql.update("DELETE FROM web_profiles WHERE account_id = ?", id);
        sql.update("INSERT INTO web_profiles VALUES (?, ?, ?, ?, ?, ?)", id, profile, seen, matches,
                input.flag("leaderboards", privacy.leaderboards), input.optional("bio", privacy.bio, 160));
        people.remove(id);
        return me(player(id));
    }

    /** Signed directory history can be changed only by its owner. */

    private Object rename(Player own) {
        input.action = "WEB_RENAME";
        input.fields("name");
        String name = input.text("name", 16);
        if (!own.key.isEmpty()) return Map.of("name", own.name, "link", "openrac://rename?name=" + URLEncoder.encode(name, StandardCharsets.UTF_8));

        auth.call(WebOp.RENAME, id, 0, name, session.hash() + "::" + own.name);
        return Map.of("name", name);
    }

    /** A bound account needs the same signed tombstone as game deletion. */

    Object delete(String verifier) {
        Player own = player(id);
        if (own == null) throw Problem.unauthorized();

        input.action = "WEB_DELETE";
        if (!own.role.equals("player")) throw new Problem(409, "STAFF_ACCOUNT", "Have another operator revoke the role first.");
        if (!own.key.isEmpty()) return Map.of("status", "launcher_required", "link", "openrac://delete?account=" + id);

        if (verifier == null) throw Problem.unauthorized();

        auth.call(WebOp.DELETE, id, 0, "", session.hash() + ":" + PlayerKeys.hash(verifier) + ":" + own.name);
        return Map.of("status", "deleted");
    }

    /** Private home records exist only after key binding. */

    private WebReply home() {
        if (home == null) home = player(id).key.isEmpty() ? new WebReply("ok", id) : auth.call(WebOp.HOME, id, 0, "", "");

        return home;
    }

    /** Do not transport keyless relationships outside the signed social home. */

    private Object social(WebOp op, long peer) {
        input.action = "WEB_" + op;
        input.target = Long.toString(peer);
        if (player(id).key.isEmpty()) throw new Problem(409, "KEY_REQUIRED", "Bind a launcher key first.");

        auth.call(op, id, peer, "", "");
        return Map.of("ok", true);
    }

    private List<Map<String, String>> devices() {
        return home().devices().stream().sorted().map(key -> Map.of("id", key)).toList();
    }

    private List<Map<String, Object>> friends() {
        return home().friends().entrySet().stream().sorted(Map.Entry.comparingByKey()).filter(entry -> player(entry.getKey()) != null).map(entry -> {
            Map<String, Object> result = player(entry.getKey()).summary();
            result.put("status", entry.getValue());
            return result;
        }).toList();
    }

    private List<Map<String, Object>> blocks() {
        return home().blocks().stream().sorted().map(this::player).filter(java.util.Objects::nonNull).map(Player::summary).toList();
    }

    private Object membership() {
        return home().clans().isEmpty() ? Map.of() : Map.of("clan", clan(home().clans().getFirst()));
    }

    List<WebClan> clans() {
        if (clans == null) clans = auth.call(WebOp.CLANS, 0, 0, "", "").clans();

        return clans;
    }

    /** Tags are optional and can be duplicated in the game. */

    String tag(WebClan clan) {
        if (clan.tag().isEmpty() || clans().stream().filter(c -> c.tag().equalsIgnoreCase(clan.tag())).limit(2).count() > 1) return "#" + clan.id();

        return clan.tag();
    }

    private Object clan(WebClan clan) {
        return Map.of("id", clan.id(), "tag", tag(clan), "name", clan.name(), "members", clan.members().stream().map(this::player)
                .filter(p -> p != null && visible(p, p.privacy.profile)).map(Player::summary).toList());
    }

    /** Exact account and key ownership exclude unrelated players behind shared addresses. */

    private List<Map<String, Object>> sanctions(Player account) {
        return sql.queryAll("""
                SELECT s.*, a.id AS appeal_id, a.message, a.issued AS filed, a.decision FROM (
                    SELECT id, 'ban' AS kind, server_scope, reason, issued, expires, revoked, false AS chat, false AS voice
                    FROM bans WHERE (target = 'ACCOUNT' AND subject = ?) OR (target = 'PLAYER_KEY' AND subject = ? AND subject <> '')
                        OR id IN (SELECT ban_id FROM sanction_accounts WHERE account_id = ?)
                    UNION ALL
                    SELECT id, 'mute', server_scope, reason, issued, expires, NULL, chat, voice FROM mutes WHERE account_id = ?
                ) s LEFT JOIN player_appeals a ON a.ban_id = s.id ORDER BY s.issued DESC, s.id
                """, row -> {
            long expires = row.getLong("expires");
            String key = row.getString("id");
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", key);
            item.put("kind", row.getString("kind"));
            item.put("scope", row.getString("server_scope"));
            item.put("reason", row.getString("reason"));
            item.put("issuedAt", Dashboard.iso(row.getLong("issued")));
            item.put("chat", row.getBoolean("chat"));
            item.put("voice", row.getBoolean("voice"));
            item.put("active", row.getObject("revoked") == null && expires > System.currentTimeMillis());
            if (expires != Long.MAX_VALUE) item.put("expiresAt", Dashboard.iso(expires));
            if (row.getString("appeal_id") != null) item.put("appeal", Map.of("id", row.getString("appeal_id"), "ban", key, "actor", id,
                    "message", row.getString("message"), "issuedAt", Dashboard.iso(row.getLong("filed")),
                    "decision", java.util.Objects.toString(row.getString("decision"), "")));

            return item;
        }, Long.toString(id), account.key, id, id);
    }

    /** The unique sanction id also protects against two simultaneous submissions. */

    private Object appeal(Player own) {
        input.fields("sanction", "message");
        input.action = "WEB_APPEAL";
        input.target = input.text("sanction", 36);
        Map<String, Object> match = sanctions(own).stream().filter(s -> input.target.equals(s.get("id"))).findFirst().orElseThrow(Problem::missing);
        if (match.containsKey("appeal")) throw new Problem(409, "ALREADY_APPEALED", "This sanction already has an appeal.");

        String appeal = UUID.randomUUID().toString();
        sql.update("INSERT INTO player_appeals VALUES (?, ?, ?, ?, ?, NULL, NULL, NULL)", appeal, input.target, id, System.currentTimeMillis(),
                input.text("message", 1024));
        return Map.of("id", appeal);
    }

    /** The owner alone may read the complete set of switches. */

    record Privacy(String profile, String lastSeen, String matches, boolean leaderboards, String bio) {}

    /** Keep credentials, last login and keys out of public summaries. */

    record Player(long id, String name, String key, boolean password, String role, String seen, Privacy privacy) {
        Map<String, Object> summary() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("account", id);
            result.put("name", name);
            result.put("tag", key.isEmpty() ? "" : key.substring(0, 4).toUpperCase(Locale.ROOT));
            return result;
        }
    }
}
