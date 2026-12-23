package com.openrac.api;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.netty.util.NetUtil;

import com.openrac.hub.database.Sql;
import com.openrac.identity.ServerKey;
import com.openrac.utils.logger.Log;

import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Authorizes, executes, projects and audits one complete request. */

final class Router {
    static final Gson json = new Gson();
    private final Storage storage;
    private final Auth auth;
    private final WebAuth web;
    private final HubLink hub;
    final Dashboard live;

    GameReports reports;

    Router(Storage storage, ServerKey identity, HubLink hub, Clock clock) {
        this.storage = storage;
        this.hub = hub;
        auth = new Auth(identity, clock);
        live = new Dashboard(hub, storage);
        web = new WebAuth(storage, hub, live, clock);
    }

    Response handle(String method, String uri, String ip, String authorization, boolean header, String content) {
        return handle(method, uri, ip, authorization, header, content, true);
    }

    /** Automatic browser refreshes must respect the operator's idle deadline. */

    Response handle(String method, String uri, String ip, String authorization, boolean header, String content, boolean interactive) {
        return handle(method, uri, ip, authorization, header, content, interactive, "");
    }

    /** The site forwards exactly one validated browser origin. */

    Response handle(String method, String uri, String ip, String authorization, boolean header, String content, boolean interactive, String origin) {
        Input input = null;
        try {
            input = new Input(method, uri, ip, authorization, header, content);
            if (!input.mutation && !content.isEmpty() || input.mutation && !input.filters.isEmpty()) throw Problem.invalid();

            if (input.path.equals("/v1/health") && !input.mutation) return health();
            if (input.path.equals("/v1/version") && !input.mutation) return ok(Map.of("version", "1.0.0", "api", "v1"));

            input.origin = origin;
            boolean website = input.path.startsWith("/v1/web/");
            // Launcher polling consumes approval despite using GET.
            if (website && (input.mutation || input.path.startsWith("/v1/web/login/launcher/")) || input.path.equals("/v1/auth/web"))
                web.origin(input);

            if (input.mutation && !website && !header) throw new Problem(403, "ADMIN_HEADER_REQUIRED", "Missing administrative request header.");
            storage.refresh();
            return perform(input, interactive);
        } catch (Problem problem) {
            return failed(input, method, ip, problem);
        } catch (RuntimeException unavailable) {
            return failed(input, method, ip, Problem.unavailable());
        }
    }

    /** @return Service readiness without addresses or credentials. */

    private Response health() {
        String db;
        try {
            storage.sql.queryOne("SELECT id FROM admin_settings WHERE id = 1", row -> row.getInt(1));
            db = storage.memory() ? "MEMORY" : "UP";
        } catch (RuntimeException unavailable) {
            db = "DOWN";
        }
        return ok(Map.of("api", "UP", "db", db, "hub", live.online() ? "UP" : "DOWN"));
    }

    /**
     * @param input Request and its audit context.
     * @return The committed result after authorization and audit.
     */

    private Response perform(Input input, boolean interactive) {
        // Password work and launcher waits must never pin a database connection.
        boolean website = input.path.startsWith("/v1/web/");
        Function<Sql, Object> prepared;
        if (website) prepared = web.prepare(input);
        else if (input.method.equals("POST") && input.path.equals("/v1/auth/login")) {
            input.action = "AUTH_LOGIN";
            prepared = auth.login(input, storage.sql);
        } else prepared = null;

        Response[] result = new Response[1];
        storage.sql.transaction(tx -> {
            // Website operations lock only when committing a sensitive change.
            if (input.mutation && !website) Operators.lock(tx);

            Object body;
            if (prepared != null) body = prepared.apply(tx);
            else if (input.method.equals("POST") && input.path.equals("/v1/auth/web")) {
                input.fields();
                input.action = "AUTH_WEB";
                body = auth.website(input, tx, web.session(input, tx).account());
            } else if (input.method.equals("POST") && Set.of("/v1/auth/totp", "/v1/auth/totp/setup").contains(input.path)) {
                input.action = input.path.substring(4).replace('/', '_').toUpperCase(java.util.Locale.ROOT);
                body = auth.authenticate(input, tx);
            } else {
                Auth.Principal principal = auth.session(input, tx, input.mutation || interactive && !input.path.equals("/v1/events/stream"));
                input.action = operation(input);
                body = dispatch(input, tx, principal);
                JsonElement safe = json.toJsonTree(body);
                protect(safe, principal.role(), input);
                body = safe;
            }
            if (input.mutation || input.reveal) audit(input, tx, "OK");
            if (input.retained > 0) storage.retain(tx, input.retained);

            result[0] = ok(body);
        });
        if (reports != null && (input.action.equals("REPORT_ACCEPT") || input.action.equals("REPORT_DISMISS")))
            reports.reviewed(input.target, input.actor, input.action.equals("REPORT_ACCEPT"));
        // Only committed policy is distributed. Reconnect retries an interrupted update.
        boolean listChange = input.mutation && input.action.startsWith("BAN_LIST_");
        if (listChange) Log.info("BAN_LIST_CHANGE action=" + input.action + " target=" + input.target + " actor=" + input.actor + ".");
        if (listChange || Set.of("BAN", "UNBAN", "MUTE", "UPDATE_SETTINGS", "APPEAL", "SERVER_ROLE", "GRANT", "REVOKE").contains(input.action)) live.refreshPolicy();
        // Website traffic must never appear on the operator event stream.
        if (input.path.startsWith("/v1/web/")) return result[0];

        if (input.mutation && !input.path.startsWith("/v1/auth/")) live.action(input);
        if (Set.of("GRANT", "REVOKE", "RESET_TOTP", "LOGOUT").contains(input.action)) live.heartbeat(this);

        return result[0];
    }

    /**
     * @param input Request whose target is resolved from the path.
     * @return The permission and audit name for this route.
     */

    private String operation(Input input) {
        String path = input.path;
        if (input.method.equals("POST") && path.matches("/v1/reports/[a-f0-9-]{36}/review")) {
            input.target = input.parts[1];
            return "REPORT_REVIEW";
        }
        if (path.matches("/v1/fairplay/flags/[1-9][0-9]{0,17}/(review|evidence)")) {
            input.target = input.parts[2];
            path = "/v1/fairplay/flags/{}/" + input.parts[3];
        }
        if (input.method.equals("GET") && input.path.matches("/v1/admins/[1-9][0-9]{0,17}/history")) {
            input.target = input.parts[1];
            return "ROLE_HISTORY";
        }
        if (input.method.equals("POST") && input.path.matches("/v1/admins/[1-9][0-9]{0,17}/totp/reset")) {
            input.target = input.parts[1];
            return "RESET_TOTP";
        }
        if (input.parts.length > 1 && Set.of("servers", "rooms", "players", "matches", "analytics", "bans", "ban-lists", "signed-results", "verified-rankings", "clans", "recoveries").contains(input.parts[0])) {
            input.target = input.parts[1];
            path = "/v1/" + input.parts[0] + "/{}";
            if (input.parts.length > 2) path += "/" + input.parts[2];
            if (input.parts.length == 5 && input.parts[2].equals("members")) path += "/{}/" + input.parts[4];
            else if (input.parts.length > 3) throw Problem.missing();
        }
        return switch (input.method + " " + path) {
            case "GET /v1/auth/me" -> "ME";
            case "POST /v1/auth/logout" -> "LOGOUT";
            case "GET /v1/overview" -> "OVERVIEW";
            case "GET /v1/catalog" -> "CATALOG";
            case "GET /v1/servers" -> "SERVERS";
            case "GET /v1/servers/{}" -> "SERVER";
            case "GET /v1/servers/{}/ui" -> "SERVER_UI";
            case "POST /v1/servers/{}/drain" -> "DRAIN";
            case "POST /v1/servers/{}/notice" -> "NOTICE";
            case "GET /v1/rooms" -> "ROOMS";
            case "GET /v1/rooms/{}" -> "ROOM";
            case "POST /v1/rooms/{}/close" -> "CLOSE_ROOM";
            case "POST /v1/rooms/{}/members/{}/kick" -> "KICK";
            case "GET /v1/sessions/live" -> "SESSIONS";
            case "GET /v1/events/stream" -> "STREAM";
            case "GET /v1/players" -> "PLAYERS";
            case "GET /v1/players/{}" -> "PLAYER";
            case "POST /v1/players/{}/notes" -> "NOTES";
            case "POST /v1/players/{}/mute" -> "MUTE";
            case "GET /v1/ban-lists" -> "BAN_LIST_SUBSCRIPTIONS";
            case "POST /v1/ban-lists" -> "BAN_LIST_ADD";
            case "DELETE /v1/ban-lists/{}" -> "BAN_LIST_REMOVE";
            case "PATCH /v1/ban-lists/{}" -> "BAN_LIST_ROTATE";
            case "GET /v1/ban-lists/{}/status" -> "BAN_LIST_STATUS";
            case "GET /v1/ban-lists/{}/preview" -> "BAN_LIST_PREVIEW";
            case "GET /v1/ban-lists/{}/exceptions" -> "BAN_LIST_EXCEPTIONS";
            case "POST /v1/ban-lists/{}/exceptions" -> "BAN_LIST_EXEMPT";
            case "DELETE /v1/ban-lists/{}/exceptions" -> "BAN_LIST_RESTORE";
            case "POST /v1/ban-list-revocations" -> "BAN_LIST_REVOKE";
            case "GET /v1/reports" -> "REPORTS";
            case "GET /v1/appeals" -> "APPEALS";
            case "POST /v1/appeals" -> "APPEAL";
            case "GET /v1/server-roles" -> "SERVER_ROLES";
            case "POST /v1/server-roles" -> "SERVER_ROLE";
            case "GET /v1/bans" -> "BANS";
            case "POST /v1/bans" -> "BAN";
            case "DELETE /v1/bans/{}" -> "UNBAN";
            case "GET /v1/clans" -> "CLANS";
            case "GET /v1/clans/{}" -> "CLAN";
            case "POST /v1/clans/{}/moderate" -> "MODERATE_CLAN";
            case "GET /v1/recoveries" -> "RECOVERIES";
            case "GET /v1/recoveries/{}" -> "RECOVERY";
            case "POST /v1/recoveries/{}/cancel" -> "CANCEL_RECOVERY";
            case "GET /v1/mirrors" -> "MIRRORS";
            case "GET /v1/signed-results" -> "SIGNED_RESULTS";
            case "GET /v1/signed-results/{}" -> "SIGNED_RESULT";
            case "GET /v1/signed-results/{}/receipts" -> "RESULT_RECEIPTS";
            case "GET /v1/verified-rankings/{}" -> "VERIFIED_RANKING";
            case "GET /v1/matches" -> "MATCHES";
            case "GET /v1/matches/{}" -> "MATCH";
            case "GET /v1/analytics/{}" -> "ANALYTICS";
            case "GET /v1/fairplay/events" -> "FAIRPLAY";
            case "GET /v1/fairplay/flags" -> "FAIRPLAY_FLAGS";
            case "GET /v1/fairplay/flags/{}/evidence" -> "FAIRPLAY_EVIDENCE";
            case "POST /v1/fairplay/flags/{}/review" -> "FAIRPLAY_REVIEW";
            case "GET /v1/audit" -> "AUDIT";
            case "GET /v1/admins" -> "ADMINS";
            case "PUT /v1/admins", "POST /v1/admins" -> "GRANT";
            case "DELETE /v1/admins" -> "REVOKE";
            case "GET /v1/settings" -> "SETTINGS";
            case "PATCH /v1/settings" -> "UPDATE_SETTINGS";
            default -> throw Problem.missing();
        };
    }

    /**
     * @param input Validated request.
     * @param sql Request transaction.
     * @param actor Current session principal.
     * @return The resource before personal data projection.
     */

    private Object dispatch(Input input, Sql sql, Auth.Principal actor) {
        if (!Set.of("STREAM", "ROOMS", "AUDIT", "PLAYERS", "MATCHES", "FAIRPLAY", "FAIRPLAY_FLAGS", "ANALYTICS").contains(input.action)) input.query();

        // A regional appointment cannot exercise global administration.
        if (input.mutation && !Set.of("LOGOUT", "DRAIN", "NOTICE", "CLOSE_ROOM", "KICK", "MUTE", "BAN", "UNBAN", "REPORT_REVIEW").contains(input.action))
            Operators.policy(sql, actor.id()).require("");

        if (input.action.startsWith("BAN_LIST_")) return BanLists.dispatch(input, sql, actor.role());

        return switch (input.action) {
            case "ME" -> actor.me(sql);
            case "LOGOUT" -> {
                input.fields();
                sql.update("DELETE FROM admin_sessions WHERE token_hash = ?", actor.hash());
                yield Map.of("ok", true);
            }
            case "RESET_TOTP" -> {
                actor.role().require(Role.Permission.KEYS);
                input.fields("reason");
                input.reason = input.text("reason", 512);
                long account = Input.id(input.target);
                // A stolen session must not be able to replace its own factor.
                if (actor.id() == account) throw Problem.forbidden();

                if (sql.queryOne("SELECT account_id FROM admin_roles WHERE account_id = ?", row -> row.getLong(1), account) == null)
                    throw Problem.missing();

                sql.update("DELETE FROM admin_sessions WHERE account_id = ?", account);
                sql.update("DELETE FROM admin_totp WHERE account_id = ?", account);
                sql.update("UPDATE admin_roles SET granted_at = ? WHERE account_id = ?", System.currentTimeMillis(), account);
                yield Map.of("ok", true);
            }
            case "ROLE_HISTORY" -> Operators.history(sql, input, actor);
            case "ADMINS", "GRANT", "REVOKE" -> Moderation.operators(input, sql, actor);
            case "SETTINGS", "UPDATE_SETTINGS" -> Moderation.settings(input, sql, actor.role());
            case "MUTE", "NOTES" -> Moderation.player(input, sql, actor, input.action.equals("NOTES"));
            case "REPORTS" -> AdminService.reports(sql, input, actor);
            case "REPORT_REVIEW" -> AdminService.review(sql, input, actor);
            case "APPEALS", "APPEAL" -> AdminService.appeals(sql, input, actor);
            case "SERVER_ROLES", "SERVER_ROLE" -> AdminService.roles(sql, input, actor);
            case "BAN" -> Moderation.ban(input, sql, actor);
            case "BANS" -> input.slice(sql.queryAll("SELECT * FROM bans ORDER BY issued DESC, id LIMIT ? OFFSET ?", Moderation::banRow,
                    input.limit() + 1, input.offset()));
            case "UNBAN" -> Moderation.revoke(input, sql, actor);
            case "AUDIT" -> Moderation.audit(input, sql);
            case "CLANS", "CLAN", "MODERATE_CLAN", "RECOVERIES", "RECOVERY", "CANCEL_RECOVERY", "MIRRORS" ->
                    Social.dispatch(input, sql, actor, hub);
            case "SIGNED_RESULTS", "SIGNED_RESULT", "RESULT_RECEIPTS", "VERIFIED_RANKING" ->
                    Results.read(input, sql, actor.role(), storage.memory());
            case "PLAYERS", "PLAYER", "MATCHES", "MATCH", "FAIRPLAY" -> new History(sql, storage.memory(), live).query(input);
            case "FAIRPLAY_FLAGS" -> FairPlay.flags(input, sql, live);
            case "FAIRPLAY_EVIDENCE" -> FairPlay.evidence(input, sql, live, storage.memory());
            case "FAIRPLAY_REVIEW" -> FairPlay.review(input, sql, actor);
            case "ANALYTICS" -> Analytics.query(sql, input);
            case "STREAM" -> {
                input.query("chat");
                if (!Set.of("", "false", "true").contains(input.get("chat"))) throw Problem.invalid();

                boolean chat = input.get("chat").equals("true");
                if (chat) actor.role().require(Role.Permission.LIVE_CHAT);

                yield Map.of("ready", true, "chat", chat);
            }
            case "CATALOG" -> Names.catalog();
            case "SERVER_UI" -> live.menus(input, actor.role());
            case "DRAIN", "NOTICE", "CLOSE_ROOM", "KICK" -> live.command(input, actor, sql);
            default -> live.read(input, sql);
        };
    }

    /** Apply the same reveal policy at every nesting depth. */

    private void protect(JsonElement element, Role role, Input input) {
        if (element.isJsonArray()) {
            element.getAsJsonArray().forEach(child -> protect(child, role, input));
            return;
        }
        if (!element.isJsonObject()) return;

        JsonObject object = element.getAsJsonObject();
        for (String key : object.keySet()) {
            JsonElement value = object.get(key);
            if (!value.isJsonPrimitive()) {
                protect(value, role, input);
                continue;
            }
            String text = value.getAsString();
            if (text.isEmpty()) continue;

            /* A registration's host is not player data and is never audited. Player addresses are masked unless the reader
             * holds PERSONAL_DATA and asked for them with reveal=true, and only then does a REVEAL record follow. */
            boolean registration = key.equals("host") && (NetUtil.isValidIpV4Address(text) || NetUtil.isValidIpV6Address(text));
            boolean personal = key.equals("ip") || key.equals("clientIp") || key.equals("email")
                    || key.equals("value") && object.has("target") && Set.of("ip", "ip_prefix", "device").contains(object.get("target").getAsString());
            if (registration && !role.allows(Role.Permission.PERSONAL_DATA)) object.addProperty(key, "MASKED");
            if (!personal) continue;

            if (role.allows(Role.Permission.PERSONAL_DATA) && input.addresses) input.reveal = true;
            else object.addProperty(key, "MASKED");
        }
    }

    /**
     * Record writes and privileged projections separately.
     * @param input Request and its audit context.
     * @param sql Request transaction.
     * @param result Operation outcome.
     */

    private void audit(Input input, Sql sql, String result) {
        if (input.mutation) Operators.audit(sql, input.actor, input.action, input.target, input.reason, result, input.ip);
        if (input.reveal) Operators.audit(sql, input.actor, "REVEAL", input.target, input.action, result, input.ip);
    }

    Response reject(String method, String ip, Problem problem) {
        return failed(null, method, ip, problem);
    }

    /**
     * @param input Request if decoding completed.
     * @param method HTTP verb.
     * @param ip Verified peer address.
     * @param problem Public failure to record.
     * @return A public failure with no internal exception detail.
     */

    private Response failed(Input input, String method, String ip, Problem problem) {
        try {
            if (input == null && !method.equals("GET")) Operators.audit(storage.sql, "ANONYMOUS", "INVALID_REQUEST", "", "", problem.code, ip);
            else if (input != null) audit(input, storage.sql, problem.code);
        } catch (RuntimeException unavailable) {
            problem = Problem.unavailable();
        }
        return new Response(problem.status, json.toJson(problem.body()));
    }

    /**
     * @param body Authorized response projection.
     * @return An uncached JSON success.
     */

    private Response ok(Object body) {
        return new Response(200, json.toJson(body));
    }

    void sweep() {
        auth.expire(storage.sql);
        web.expire(storage.sql);
    }

    boolean active(String authorization, boolean chat) {
        try {
            Auth.Principal principal = auth.session(new Input("GET", "/v1/events/stream", "", authorization, false, ""), storage.sql, false);
            return !chat || principal.role().allows(Role.Permission.LIVE_CHAT);
        } catch (RuntimeException expired) {
            return false;
        }
    }

    /** Pre-encoded, bounded by pagination and input limits. */

    record Response(int status, String body) {}
}
