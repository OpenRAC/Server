package com.openrac.api;

import com.openrac.hub.accounts.AccountController;
import com.openrac.hub.database.Sql;
import com.openrac.identity.PlayerKeys;
import com.openrac.identity.ServerKey;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/** A password authorizes a short, peer-bound challenge only. */

final class Auth {
    private static final long IDLE = 1_800_000;
    private static final long ABSOLUTE = 43_200_000;
    private static final long STEP = 30_000;
    private static final long WINDOW = 600_000;
    private final ExpiringTable<Challenge> pending = new ExpiringTable<>(2048, 300_000);
    private final ExpiringTable<Attempts> names = new ExpiringTable<>(20_000, WINDOW);
    private final ExpiringTable<Attempts> addresses = new ExpiringTable<>(20_000, WINDOW);
    private final String dummy = Passwords.hash(Factors.token());
    private final Factors factors;
    private final Clock clock;

    Auth(ServerKey identity, Clock clock) {
        factors = new Factors(identity);
        this.clock = clock;
    }

    /** Throttling survives transaction rollback on bad credentials. */

    synchronized Object authenticate(Input input, Sql sql) {
        long now = clock.millis();
        Attempts peer = rate(addresses, "IP:" + input.peer, 100, now);
        input.fields("challenge", "code");
        Challenge challenge = pending.remove(PlayerKeys.hash(input.text("challenge", 64)), now);
        if (challenge == null || !challenge.ip.equals(input.ip)) {
            peer.failures++;
            throw Problem.unauthorized();
        }
        String username = challenge.username;
        Attempts account = rate(names, "NAME:" + username.toLowerCase(Locale.ROOT), 40, now);
        try {
            Identity identity = identity(sql, username);
            if (identity != null) input.actor = Long.toString(identity.id);

            // A host-side role or password change invalidates outstanding challenges.
            if (identity == null || identity.id != challenge.id || identity.granted != challenge.granted
                    || !Factors.equal(challenge.credential, PlayerKeys.hash(identity.credential()))) throw Problem.unauthorized();

            Object response = finish(input, sql, identity, challenge, now);
            account.failures = 0;
            return response;
        } catch (Problem failure) {
            account.failures++;
            peer.failures++;
            throw failure;
        }
    }

    /**
     * @param key Namespaced address or account.
     * @param limit Request allowance per window.
     * @param now Clock in milliseconds.
     * @return The current window after charging one request.
     */

    private Attempts rate(ExpiringTable<Attempts> table, String key, int limit, long now) {
        Attempts attempts = table.get(key, now);
        if (attempts == null) {
            attempts = new Attempts();
            table.put(key, attempts, now);
        }
        if (++attempts.requests > limit || attempts.failures >= (limit == 40 ? 5 : 30)) throw limited();

        return attempts;
    }

    /** @return The same rejection for peer and account limits. */

    private Problem limited() {
        return new Problem(429, "RATE_LIMITED", "Wait before trying again.");
    }

    /**
     * @param sql Login transaction.
     * @param name Validated hub name.
     * @return An operator credential or null for all other accounts.
     */

    private Identity identity(Sql sql, String name) {
        return sql.queryOne("""
                SELECT a.id, a.name, COALESCE(w.password_hash, a.password_hash, r.password_hash), r.granted_at,
                    t.sealed_seed, t.last_step, COALESCE(a.password_hash, r.password_hash), a.player_key
                FROM accounts a JOIN admin_roles r ON r.account_id = a.id LEFT JOIN admin_totp t ON t.account_id = a.id
                LEFT JOIN web_credentials w ON w.account_id = a.id LEFT JOIN staff_policy p ON p.account_id = a.id
                WHERE lower(a.name) = lower(?) AND (p.expires IS NULL OR p.expires = 0 OR p.expires > ?)
                """, row -> new Identity(row.getLong(1), row.getString(2), row.getString(3), row.getLong(4), row.getString(5), row.getLong(6),
                        row.getString(7), row.getString(8)), name, clock.millis());
    }

    /** Snapshot both credentials before bcrypt and recheck the grant under the operator lock. */

    Function<Sql, Object> login(Input input, Sql sql) {
        input.fields("username", "password");
        String username = input.text("username", 16);
        if (!AccountController.isValidName(username)) throw Problem.invalid();

        Attempts peer;
        Attempts account;
        synchronized (this) {
            long now = clock.millis();
            peer = rate(addresses, "IP:" + input.peer, 100, now);
            account = rate(names, "NAME:" + username.toLowerCase(Locale.ROOT), 40, now);
        }
        Identity before = identity(sql, username);
        if (before != null) input.actor = Long.toString(before.id);

        if (!verify(input, before)) {
            synchronized (this) {
                account.failures++;
                peer.failures++;
            }
            throw Problem.unauthorized();
        }
        return tx -> {
            Identity current = identity(tx, username);
            if (current == null || before.id != current.id || before.granted != current.granted
                    || !before.credential().equals(current.credential())) throw Problem.unauthorized();

            synchronized (this) {
                return challenge(input, current, clock.millis());
            }
        };
    }

    /** A legacy panel password can remain valid beside a website credential. */

    private boolean verify(Input input, Identity identity) {
        String password = input.optional("password", "", 72);
        if (password.isEmpty() || password.getBytes(StandardCharsets.UTF_8).length > 72) return false;

        // Use the same bcrypt work for unknown names and non-admins.
        String expected = identity == null || identity.password == null ? dummy : identity.password;
        boolean valid = Passwords.matches(password, expected);
        // Keep previously provisioned operators working after adding a website password.
        if (!valid && identity != null && identity.legacy != null && !identity.legacy.equals(expected))
            valid = Passwords.matches(password, identity.legacy);

        return valid && identity != null && identity.password != null;
    }

    /** A website bearer authorizes only the first step of staff authentication. */

    synchronized Object website(Input input, Sql sql, long account) {
        long now = clock.millis();
        rate(names, "WEB:" + account, 40, now);
        String name = sql.queryOne("SELECT name FROM accounts WHERE id = ?", row -> row.getString(1), account);
        Identity identity = identity(sql, name);
        if (identity == null || identity.id != account) throw Problem.unauthorized();

        return challenge(input, identity, now);
    }

    /** Enrollment still requires a fresh authenticator proof. */

    private Object challenge(Input input, Identity identity, long now) {
        String token = Factors.token();
        byte[] seed = identity.seed == null ? Factors.random(20) : null;
        pending.put(PlayerKeys.hash(token), new Challenge(identity.id, identity.name, identity.granted, PlayerKeys.hash(identity.credential()), input.ip,
                seed), now);
        if (seed == null) return Map.of("status", "totp_required", "challenge", token);

        String label = URLEncoder.encode(identity.name, StandardCharsets.UTF_8).replace("+", "%20");
        return Map.of("status", "totp_setup_required", "challenge", token,
                "provisioningUri", "otpauth://totp/OpenRAC:" + label + "?secret=" + Factors.base32(seed) + "&issuer=OpenRAC&digits=6&period=30");
    }

    /**
     * @param input Factor submission.
     * @param sql Enrollment or login transaction.
     * @param identity Operator read after locking.
     * @param challenge Consumed password challenge.
     * @param now Clock in milliseconds.
     * @return A fresh session and any newly issued recovery codes.
     */

    private Object finish(Input input, Sql sql, Identity identity, Challenge challenge, long now) {
        boolean setup = input.path.endsWith("/setup");
        if (setup != (identity.seed == null) || setup != (challenge.seed != null)) throw Problem.unauthorized();

        String code = input.text("code", 32);
        List<String> recovery = new ArrayList<>();
        if (!setup && code.matches("[A-Z2-7]{26}")) recover(sql, identity.id, code);
        else {
            byte[] seed = setup ? challenge.seed : factors.open(identity.id, identity.seed);
            long accepted = -1;
            // Tolerate one clock step either way, never reuse an accepted step.
            for (long step = now / STEP - 1; step <= now / STEP + 1; step++)
                if (Factors.equal(code, Factors.code(seed, step)) && step > identity.step) accepted = step;

            if (accepted < 0) throw Problem.unauthorized();

            if (setup) {
                sql.update("INSERT INTO admin_totp VALUES (?, ?, ?)", identity.id, factors.seal(identity.id, seed), accepted);
                for (int index = 0; index < 10; index++) {
                    String value = Factors.base32(Factors.random(16));
                    sql.update("INSERT INTO admin_recovery_codes VALUES (?, ?)", identity.id, PlayerKeys.hash(value));
                    recovery.add(value);
                }
            } else sql.update("UPDATE admin_totp SET last_step = ? WHERE account_id = ?", accepted, identity.id);
        }
        String token = Factors.token();
        sql.update("INSERT INTO admin_sessions VALUES (?, ?, ?, ?)", PlayerKeys.hash(token), identity.id, now, now);
        return Map.of("token", token, "expiresAt", Instant.ofEpochMilli(now + ABSOLUTE).toString(), "recoveryCodes", recovery);
    }

    /**
     * Consume one recovery code within the login transaction.
     * @param sql Login transaction.
     * @param account Enrolled operator id.
     * @param code Candidate single-use code.
     */

    private void recover(Sql sql, long account, String code) {
        String hash = PlayerKeys.hash(code);
        List<String> hashes = sql.queryAll("SELECT code_hash FROM admin_recovery_codes WHERE account_id = ? FOR UPDATE", row -> row.getString(1), account);
        boolean known = false;
        for (String saved : hashes) known |= Factors.equal(saved, hash);

        if (!known) throw Problem.unauthorized();

        sql.update("DELETE FROM admin_recovery_codes WHERE account_id = ? AND code_hash = ?", account, hash);
    }

    Principal session(Input input, Sql sql, boolean touch) {
        boolean authEndpoint = input.path.startsWith("/v1/auth/");
        if (authEndpoint) sessionRate(addresses, "PEER:" + input.peer);
        String authorization = input.authorization;
        if (!authorization.matches("Bearer [A-Za-z0-9_-]{43}")) throw Problem.unauthorized();

        long now = clock.millis();
        String hash = PlayerKeys.hash(authorization.substring(7));
        Principal principal = sql.queryOne("""
                SELECT a.id, a.name, r.role_name, s.token_hash FROM admin_sessions s
                JOIN admin_roles r ON s.account_id = r.account_id JOIN accounts a ON a.id = s.account_id
                LEFT JOIN staff_policy p ON p.account_id = a.id
                WHERE s.token_hash = ? AND s.issued > ? AND s.touched > ?
                AND (p.expires IS NULL OR p.expires = 0 OR p.expires > ?)
                """, row -> new Principal(row.getLong(1), row.getString(2), Role.valueOf(row.getString(3)), row.getString(4)), hash, now - ABSOLUTE, now - IDLE, now);
        if (principal == null || !Factors.equal(principal.hash, hash)) throw Problem.unauthorized();

        input.actor = Long.toString(principal.id);
        if (authEndpoint) sessionRate(names, "ACCOUNT:" + principal.id);
        if (touch) sql.update("UPDATE admin_sessions SET touched = ? WHERE token_hash = ?", now, hash);

        return principal;
    }

    /**
     * Bound authenticated session checks separately from password attempts.
     * @param key Namespaced peer or operator id.
     */

    private synchronized void sessionRate(ExpiringTable<Attempts> table, String key) {
        rate(table, key, 1200, clock.millis());
    }

    void expire(Sql sql) {
        long now = clock.millis();
        sql.update("DELETE FROM admin_sessions WHERE issued <= ? OR touched <= ?", now - ABSOLUTE, now - IDLE);
    }

    /** Two limits per window, one for requests and one for failures. */

    private static final class Attempts {
        int requests;
        int failures;
    }

    /** Internal state never projected into an HTTP response. */

    private record Identity(long id, String name, String password, long granted, String seed, long step, String legacy, String root) {
        String credential() {
            return password + ":" + legacy + ":" + root;
        }
    }

    /** A challenge is consumed even on a wrong code. */

    private record Challenge(long id, String username, long granted, String credential, String ip, byte[] seed) {}

    /** Only explicit account fields leave the API. */

    record Principal(long id, String name, Role role, String hash) {
        Object me(Sql sql) {
            Map<String, Object> result = new HashMap<>();
            result.put("account", Map.of("id", id, "username", name));
            result.put("role", role.wire());
            result.put("permissions", role.permissions());
            Operators.policy(sql, id).describe(result);
            return result;
        }
    }
}
