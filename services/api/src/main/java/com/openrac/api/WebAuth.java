package com.openrac.api;

import io.netty.util.NetUtil;

import com.openrac.hub.database.Sql;
import com.openrac.net.packets.model.WebNetwork;
import com.openrac.identity.PlayerKeys;
import com.openrac.net.packets.model.Admin.WebOp;
import com.openrac.net.packets.model.Admin.WebReply;
import com.openrac.net.packets.model.Admin.WebRequest;
import com.openrac.system.Environment;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Objects;
import java.util.function.Function;

/** Website credentials, work tickets and sessions are independent of the game and panel. */

final class WebAuth {
    private static final long SESSION = 30 * AdminService.DAY;
    private static final long FRESH = 300_000;
    private static final int WORK_BITS = 16;
    private static final Set<String> common = Set.of("1234567890", "12345678910", "12345678901", "123456789012", "0123456789",
            "1234512345", "1111111111", "0000000000", "0987654321", "9876543210", "123456789a", "password123", "password1234",
            "password123!", "password1!", "password12", "password01", "password!!", "p@ssw0rd123", "qwertyuiop", "qwerty1234",
            "qwerty12345", "qwertyuiop123", "qwertyasdf", "asdfghjkl;", "abcdefghij", "abc1234567", "abc123456789", "iloveyou123",
            "letmein123", "admin12345", "administrator", "welcome123", "passwordpassword", "changeme123", "openrac123");
    private final ExpiringTable<Work> work = new ExpiringTable<>(16_384, FRESH);
    private final ExpiringTable<Window> names = new ExpiringTable<>(20_000, 600_000);
    private final ExpiringTable<Window> addresses = new ExpiringTable<>(20_000, 600_000);
    private final ExpiringTable<Window> registrations = new ExpiringTable<>(20_000, AdminService.DAY);
    private final ExpiringTable<Window> pairs = new ExpiringTable<>(20_000, 600_000);
    private final String dummy = hash(Factors.token());
    private final String origin = Environment.getString("WEB_ORIGIN", "http://localhost:3000");
    private final Storage storage;
    private final HubLink hub;
    private final Dashboard live;
    private final Clock clock;

    WebAuth(Storage storage, HubLink hub, Dashboard live, Clock clock) {
        this.storage = storage;
        this.hub = hub;
        this.live = live;
        this.clock = clock;
    }

    /** Reject absent, duplicated and foreign origins before opening a transaction. */

    void origin(Input input) {
        // A disabled site cannot accidentally trust a missing header.
        if (origin.isBlank() || origin.equals("null") || !origin.equals(input.origin))
            throw new Problem(403, "ORIGIN", "Check the website origin.");
    }

    /** One authenticated operation per HTTP request, including public lookups. */

    Function<Sql, Object> prepare(Input in) {
        String route = in.method + " " + in.path.substring(7);
        in.action = "WEB_" + in.method;
        // Administrative reveal switches have no meaning on this listener.
        if (in.addresses) throw Problem.invalid();

        if (in.path.startsWith("/v1/web/leaderboards/")) in.query("season", "search");
        else in.query();

        // Check names at the writer, including reservations made moments ago.
        if (in.method.equals("GET") && in.parts.length == 3 && in.parts[1].equals("names")) return ready(check(in));
        if (in.method.equals("GET") && in.parts.length == 4 && in.path.startsWith("/v1/web/login/launcher/")) return poll(in);

        // The PostgreSQL writer locks and validates the session in its own transaction.
        if (!storage.memory() && route.equals("POST /me/name"))
            return ready(authenticated(in, storage.sql, route, session(in, storage.sql)));

        return switch (route) {
            case "POST /register" -> register(in);
            case "POST /login" -> login(in, false);
            case "POST /login/launcher" -> ready(start(in));
            case "POST /password/reset" -> login(in, true);
            case "POST /password", "POST /recovery-codes", "DELETE /me" -> confirm(in, route);
            default -> sql -> {
                // Session removal must serialize with issuance and password changes.
                if (route.equals("POST /logout") || route.equals("DELETE /me/sessions") || route.equals("POST /me/name")) Operators.lock(sql);


                boolean open = in.method.equals("GET") && in.parts.length > 1 &&
                        Set.of("leaderboards", "servers", "players", "clans", "matches").contains(in.parts[1]);
                Session session = open && in.authorization.isEmpty() ? new Session(0, "", "", 0) : session(in, sql);
                return authenticated(in, sql, route, session);
            };
        };
    }

    /** Carry an already completed hub result into the audit transaction. */

    private Function<Sql, Object> ready(Object result) {
        return sql -> result;
    }

    /** Session reads and changes that require no password. */

    private Object authenticated(Input in, Sql sql, String route, Session session) {
        long id = session.account;
        switch (route) {
            case "POST /logout" -> {
                in.action = "WEB_LOGOUT";
                in.fields();
                sql.update("DELETE FROM web_sessions WHERE token_hash = ?", session.hash);
            }
            case "GET /me/sessions" -> {
                return in.page(sessions(sql, session));
            }
            case "DELETE /me/sessions" -> {
                in.action = "WEB_END_SESSIONS";
                in.fields("id");
                // Omission preserves the requesting device.
                if (in.body.has("id")) {
                    String target = in.text("id", 36);
                    if (sql.queryOne("SELECT id FROM web_sessions WHERE account_id = ? AND id = ?", row -> row.getString(1), id, target) == null)
                        throw Problem.missing();

                    sql.update("DELETE FROM web_sessions WHERE account_id = ? AND id = ?", id, target);
                } else sql.update("DELETE FROM web_sessions WHERE account_id = ? AND token_hash <> ?", id, session.hash);
            }
            default -> {
                return new WebPlayers(this, live, storage.memory(), in, sql, session).handle(route);
            }
        }
        return Map.of("ok", true);
    }

    /** Issue a bounded registration puzzle tied to both name and peer. */

    private Object check(Input in) {
        limit(addresses, "check:" + in.peer, 300);
        String name = in.parts[2];
        String status = hub.web(new WebRequest(WebOp.CHECK, 0, 0, name, "")).result();
        // Unavailable names need no puzzle.
        if (!status.equals("free")) return Map.of("available", false, "status", status);

        String challenge = Factors.token();
        long until;
        synchronized (work) {
            until = work.put(challenge, new Work(in.peer, name), clock.millis());
        }
        return Map.of("available", true, "status", status, "challenge", challenge, "difficulty", WORK_BITS, "expiresAt", Dashboard.iso(until));
    }

    /** A ticket can reserve exactly one spelling, even on retry. */

    private Function<Sql, Object> register(Input in) {
        in.action = "WEB_REGISTER";
        in.fields("name", "password", "challenge", "work");
        limit(addresses, "register:" + in.peer, 8);
        String name = in.text("name", 16);
        String challenge = in.text("challenge", 64);
        String nonce = in.text("work", 12);
        Work ticket;
        synchronized (work) {
            ticket = work.remove(challenge, clock.millis());
        }
        // Random tickets expire independently of the client's clock.
        if (ticket == null || !ticket.name.equals(name) || !ticket.ip.equals(in.peer)
                || !nonce.matches("[0-9]{1,12}") || !PlayerKeys.hash(challenge + ":" + nonce).startsWith("0".repeat(WORK_BITS / 4)))
            throw new Problem(422, "INVALID_WORK", "Request a new name check and solve its puzzle.");

        Window day = limit(registrations, in.peer, 5);
        String credential;
        long account;
        try {
            credential = password(in, "password");
            account = call(WebOp.REGISTER, 0, 0, name, credential).account();
        } catch (RuntimeException failure) {
            // Only registrations accepted by the hub consume the daily allowance.
            synchronized (this) {
                day.count--;
            }
            throw failure;
        }
        return sql -> {
            Operators.lock(sql);
            // The database hub already inserted the credential with the account.
            if (storage.memory()) sql.update("INSERT INTO web_credentials VALUES (?, ?)", account, credential);
            else if (!new Credential(account, credential).equals(credential(sql, name))) throw credentials();

            return issue(in, sql, account, "password", codes(sql, account));
        };
    }

    /** Authenticate unknown names with the same bcrypt cost. */

    private Function<Sql, Object> login(Input in, boolean reset) {
        in.action = reset ? "WEB_RESET" : "WEB_LOGIN";
        if (reset) in.fields("name", "code", "newPassword");
        else in.fields("name", "password");

        String name = in.text("name", 16);
        String group = reset ? "reset:" : "password:";
        String accountKey = group + name.toLowerCase(Locale.ROOT);
        Attempt attempt = new Attempt(accountKey + "\n" + in.peer, accountKey, group + in.peer);
        check(attempt);
        Credential user = credential(storage.sql, name);
        String digest = reset ? PlayerKeys.hash(in.text("code", 64)) : "";
        if (reset) {
            // Invalid recovery codes never trigger a password hash.
            if (!known(storage.sql, user == null ? 0 : user.id, digest)) throw failed(attempt);
        } else verify(in, "password", user == null ? null : user.hash, attempt);

        String replacement = reset ? password(in, "newPassword") : "";
        // A memory hub timestamps verified password logins before the audit transaction.
        if (storage.memory() && !reset) call(WebOp.SIGNED_IN, user.id, 0, name, user.hash);

        return sql -> {
            Operators.lock(sql);
            if (user == null || !user.equals(credential(sql, name))) throw credentials();

            if (reset) {
                // A competing reset or code replacement may have won the race.
                if (!known(sql, user.id, digest)) throw failed(attempt);

                sql.update("DELETE FROM web_codes WHERE account_id = ? AND code_hash = ?", user.id, digest);
                clear(attempt);
                return change(in, sql, user.id, "recovery", replacement);
            }
            clear(attempt);
            return issue(in, sql, user.id, "password", List.of());
        };
    }

    private boolean known(Sql sql, long id, String digest) {
        return sql.queryOne("SELECT code_hash FROM web_codes WHERE account_id = ? AND code_hash = ?",
                row -> row.getString(1), id, digest) != null;
    }

    private Credential credential(Sql sql, String name) {
        return sql.queryOne("""
                SELECT a.id, c.password_hash FROM accounts a LEFT JOIN web_credentials c ON c.account_id = a.id
                WHERE lower(a.name) = lower(?)
                """, row -> new Credential(row.getLong(1), row.getString(2)), name);
    }

    private String stored(Sql sql, long account) {
        return sql.queryOne("SELECT password_hash FROM web_credentials WHERE account_id = ?", row -> row.getString(1), account);
    }

    /** Restrict password changes and destructive actions to recent proof. */

    private Function<Sql, Object> confirm(Input in, String route) {
        Session before = session(in, storage.sql);
        boolean rotate = route.equals("POST /password");
        in.action = rotate ? "WEB_PASSWORD" : route.equals("DELETE /me") ? "WEB_DELETE" : "WEB_CODES";
        if (rotate) in.fields("oldPassword", "newPassword");
        else in.fields("password");

        long id = before.account;
        String expected = stored(storage.sql, id);
        Attempt attempt = new Attempt("confirm:" + id, null, null);
        boolean launcher = before.method.equals("launcher") && clock.millis() - before.issued < FRESH;
        if (!launcher) {
            check(attempt);
            verify(in, rotate ? "oldPassword" : "password", expected, attempt);
        }
        String replacement = rotate ? password(in, "newPassword") : "";
        if (!storage.memory() && route.equals("DELETE /me")) {
            Object result = new WebPlayers(this, live, false, in, storage.sql, before).delete(expected);
            clear(attempt);
            return ready(result);
        }

        return sql -> {
            Operators.lock(sql);
            // Check the session, credential and freshness again after waiting.
            if (!before.equals(session(in, sql)) || !Objects.equals(expected, stored(sql, id))
                    || launcher && clock.millis() - before.issued >= FRESH) throw credentials();

            clear(attempt);
            if (rotate) return change(in, sql, id, "password", replacement);
            if (route.equals("POST /recovery-codes")) return Map.of("recoveryCodes", codes(sql, id));

            return new WebPlayers(this, live, storage.memory(), in, sql, before).delete(expected);
        };
    }

    /** Hash only complete inputs within bcrypt's byte limit. */

    private void verify(Input in, String key, String expected, Attempt attempt) {
        String value = in.optional(key, "", 72);
        if (value.getBytes(StandardCharsets.UTF_8).length > 72 ||
                !Passwords.matches(value, expected == null ? dummy : expected) || expected == null) throw failed(attempt);
    }

    /** Rotate every website and panel session along with the credential. */

    private Object change(Input in, Sql sql, long id, String method, String hash) {
        sql.update("DELETE FROM web_credentials WHERE account_id = ?", id);
        sql.update("INSERT INTO web_credentials VALUES (?, ?)", id, hash);
        sql.update("DELETE FROM web_sessions WHERE account_id = ?", id);
        sql.update("DELETE FROM admin_sessions WHERE account_id = ?", id);
        // Only a memory hub has a separate migration verifier.
        if (storage.memory()) call(WebOp.PASSWORD, id, 0, "", hash);

        return issue(in, sql, id, method, List.of());
    }

    /** Common passwords remain common under a change of case. */

    private String password(Input in, String key) {
        String value = in.optional(key, "", 72);
        if (value.codePointCount(0, value.length()) < 10 || value.getBytes(StandardCharsets.UTF_8).length > 72 ||
                common.contains(value.toLowerCase(Locale.ROOT))) throw new Problem(422, "WEAK_PASSWORD", "Use 10 or more characters and avoid common passwords.");

        return hash(value);
    }

    /** Use the same cost as game accounts. */

    static String hash(String value) {
        return Passwords.hash(value);
    }

    /** Only the digests survive this response. */

    private List<String> codes(Sql sql, long id) {
        sql.update("DELETE FROM web_codes WHERE account_id = ?", id);
        List<String> codes = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            String code = Factors.base32(Factors.random(16));
            sql.update("INSERT INTO web_codes VALUES (?, ?)", id, PlayerKeys.hash(code));
            codes.add(code);
        }
        return codes;
    }

    /** The launcher sees the short code, never the polling credential. */

    private Object start(Input in) {
        in.fields();
        in.action = "WEB_LAUNCHER";
        limit(addresses, "launcher:" + in.peer, 40);
        String id = UUID.randomUUID().toString();
        String code = Factors.base32(Factors.random(5));
        String token = Factors.token();
        byte[] address = NetUtil.createByteArrayFromIpAddressString(in.ip);
        if (address == null) throw Problem.invalid();

        String network = WebNetwork.digest(hub.networkKey(), code, address);
        call(WebOp.START, 0, 0, code + ":" + network + ":" + origin, proof(id, token));
        return Map.of("id", id, "code", code, "link", "openrac://login?code=" + code + "&origin=" + URLEncoder.encode(origin, StandardCharsets.UTF_8),
                "pollToken", token, "expiresAt", Dashboard.iso(clock.millis() + 120000));
    }

    /** A GET may consume an approval only with the initiating credential. */

    private Function<Sql, Object> poll(Input in) {
        limit(addresses, "poll:" + in.peer, 1200);
        WebReply reply = hub.web(new WebRequest(WebOp.POLL, 0, 0, "", proof(in.parts[3], bearer(in))));
        // Failed polling cannot reveal another browser's sign-in.
        if (!reply.result().equals("approved")) return ready(Map.of("status", reply.result()));

        storage.changed();
        return sql -> {
            Operators.lock(sql);
            Map<String, Object> result = issue(in, sql, reply.account(), "launcher", List.of());
            result.put("status", "approved");
            Operators.audit(sql, in.actor, "WEB_APPROVED", in.actor, "", "OK", in.ip);
            return result;
        };
    }

    /** Bind even an intercepted poll identifier to one origin. */

    private String proof(String id, String token) {
        return PlayerKeys.hash(origin + ":" + id + ":" + token);
    }

    /** Only the service receives the new bearer. */

    private Map<String, Object> issue(Input in, Sql sql, long account, String method, List<String> recovery) {
        String token = Factors.token();
        long now = clock.millis();
        in.actor = Long.toString(account);
        // The database clock starts each new reservation period.
        if (!storage.memory()) sql.update("""
                UPDATE accounts SET last_login = CURRENT_TIMESTAMP
                WHERE id = ? AND player_key IS NULL AND password_hash IS NULL
                """, account);

        sql.update("INSERT INTO web_sessions VALUES (?, ?, ?, ?, ?, ?)", PlayerKeys.hash(token), UUID.randomUUID().toString(), account, method, now, now + SESSION);
        Map<String, Object> result = new HashMap<>();
        result.put("token", token);
        result.put("expiresAt", Dashboard.iso(now + SESSION));
        // Codes appear once at registration.
        if (!recovery.isEmpty()) result.put("recoveryCodes", recovery);

        return result;
    }

    /** Resolve only website tokens, never administrative or legacy sessions. */

    Session session(Input in, Sql sql) {
        String hash = PlayerKeys.hash(bearer(in));
        Session session = sql.queryOne("SELECT account_id, method, issued FROM web_sessions WHERE token_hash = ? AND expires > ?",
                row -> new Session(row.getLong(1), hash, row.getString(2), row.getLong(3)), hash, clock.millis());
        if (session == null) throw Problem.unauthorized();

        in.actor = Long.toString(session.account);
        return session;
    }

    /** The private listener accepts no ambient cookies. */

    private String bearer(Input in) {
        if (!in.authorization.matches("Bearer [A-Za-z0-9_-]{43}")) throw Problem.unauthorized();

        return in.authorization.substring(7);
    }

    /** The public session id cannot authenticate requests. */

    List<Map<String, Object>> sessions(Sql sql, Session session) {
        return sql.queryAll("SELECT * FROM web_sessions WHERE account_id = ? AND expires > ? ORDER BY issued DESC, id",
                row -> Map.of("id", row.getString("id"), "method", row.getString("method"), "current", session.hash.equals(row.getString("token_hash")),
                        "createdAt", Dashboard.iso(row.getLong("issued")), "expiresAt", Dashboard.iso(row.getLong("expires"))), session.account, clock.millis());
    }

    /** Translate safe directory refusals without returning hub internals. */

    WebReply call(WebOp op, long account, long peer, String value, String proof) {
        WebReply reply = hub.web(new WebRequest(op, account, peer, value, proof));
        switch (reply.result()) {
            case "ok" -> {
                // In memory the SQL projection must catch up before returning.
                if (op == WebOp.REGISTER || op == WebOp.DELETE || op == WebOp.RENAME || op == WebOp.SIGNED_IN || op == WebOp.PASSWORD)
                    storage.changed();

                return reply;
            }
            case "taken", "close", "cooldown" -> throw new Problem(409, "NAME_UNAVAILABLE", "That name is unavailable or on cooldown.");
            case "password" -> throw credentials();
            case "missing" -> throw Problem.missing();
            case "busy", "quota" -> throw limited();
            case "owner" -> throw Problem.forbidden();
            default -> throw Problem.invalid();
        }
    }

    /** Confirmation uses only the authenticated account, independent of the submitted name. */

    private record Attempt(String pair, String account, String address) {}

    private synchronized void check(Attempt attempt) {
        check(pairs, attempt.pair, 10);
        if (attempt.account == null) return;

        check(names, attempt.account, 100);
        check(addresses, attempt.address, 40);
    }

    private void check(ExpiringTable<Window> table, String key, int max) {
        Window window = table.get(key, clock.millis());
        if (window != null && window.count >= max) throw limited();
    }

    /** Charge only failed proofs, even when the transaction rolls back. */

    private synchronized Problem failed(Attempt attempt) {
        check(attempt);
        limit(pairs, attempt.pair, 10);
        if (attempt.account != null) {
            limit(names, attempt.account, 100);
            limit(addresses, attempt.address, 40);
        }
        return credentials();
    }

    private synchronized void clear(Attempt attempt) {
        pairs.remove(attempt.pair, clock.millis());
    }

    /** Never retain unbounded attacker-selected names. */

    private synchronized Window limit(ExpiringTable<Window> table, String key, int max) {
        long now = clock.millis();
        Window window = table.get(key, now);
        if (window == null) {
            window = new Window();
            table.put(key, window, now);
        }
        if (window.count >= max) throw limited();

        window.count++;
        return window;
    }

    /** Expiry is enforced on every lookup even between sweeps. */

    void expire(Sql sql) {
        sql.update("DELETE FROM web_sessions WHERE expires <= ?", clock.millis());
    }

    private static Problem limited() {
        return new Problem(429, "RATE_LIMITED", "Wait before trying again.");
    }

    private static Problem credentials() {
        return new Problem(401, "INVALID_CREDENTIALS", "Sign-in failed.");
    }

    /** One fixed throttle window. */

    private static final class Window {
        int count;
    }

    /** A single-use spelling reservation puzzle. */

    private record Work(String ip, String name) {}

    /** A stale snapshot cannot authorize a new session. */

    private record Credential(long id, String hash) {}

    /** Session state retained only while servicing a request. */

    record Session(long account, String hash, String method, long issued) {}
}
