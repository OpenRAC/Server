package com.openrac.api;

import at.favre.lib.crypto.bcrypt.BCrypt;

import com.openrac.hub.Constants;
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

/** A password authorizes a short, peer-bound challenge only. */

final class Auth {
    private static final long IDLE = 1_800_000;
    private static final long ABSOLUTE = 43_200_000;
    private static final long STEP = 30_000;
    private static final long WINDOW = 600_000;
    private final Map<String, Challenge> pending = new HashMap<>();
    private final Map<String, Attempts> rates = new HashMap<>();
    private final String dummy = BCrypt.withDefaults().hashToString(Constants.PASSWORD_COST, Factors.token().toCharArray());
    private final Factors factors;
    private final Clock clock;

    Auth(ServerKey identity, Clock clock) {
        factors = new Factors(identity);
        this.clock = clock;
    }

    /** Throttling survives transaction rollback on bad credentials. */

    synchronized Object authenticate(Input input, Sql sql) {
        long now = clock.millis();
        pending.values().removeIf(challenge -> challenge.until <= now);
        rates.values().removeIf(attempt -> attempt.until <= now);
        Attempts peer = rate("IP:" + input.ip, 100, now);
        boolean login = input.path.equals("/v1/auth/login");
        String username = "";
        Challenge challenge = null;
        if (login) {
            input.fields("username", "password");
            username = input.text("username", 16);
            if (!AccountController.isValidName(username)) throw Problem.invalid();
        } else {
            input.fields("challenge", "code");
            challenge = pending.remove(PlayerKeys.hash(input.text("challenge", 64)));
            if (challenge == null || !challenge.ip.equals(input.ip)) {
                peer.failures++;
                throw Problem.unauthorized();
            }
            username = challenge.username;
        }
        Attempts account = rate("NAME:" + username.toLowerCase(Locale.ROOT), 40, now);
        try {
            Identity identity = identity(sql, username);
            if (identity != null) input.actor = Long.toString(identity.id);

            if (login) return login(input, identity, now);

            // A host-side role or password change invalidates outstanding challenges.
            if (identity == null || identity.id != challenge.id || identity.granted != challenge.granted
                    || !Factors.equal(challenge.credential, PlayerKeys.hash(identity.password))) throw Problem.unauthorized();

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

    private Attempts rate(String key, int limit, long now) {
        // Bound the number of invented usernames retained at once.
        if (rates.size() >= 20_000 && !rates.containsKey(key)) throw limited();

        Attempts attempts = rates.computeIfAbsent(key, ignored -> new Attempts(now + WINDOW));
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
                SELECT a.id, a.name, COALESCE(a.password_hash, r.password_hash), r.granted_at, t.sealed_seed, t.last_step
                FROM accounts a JOIN admin_roles r ON r.account_id = a.id LEFT JOIN admin_totp t ON t.account_id = a.id
                WHERE lower(a.name) = lower(?) AND COALESCE(a.password_hash, r.password_hash) IS NOT NULL
                """, row -> new Identity(row.getLong(1), row.getString(2), row.getString(3), row.getLong(4), row.getString(5), row.getLong(6)), name);
    }

    /**
     * @param input Password submission.
     * @param identity Operator or null for a dummy check.
     * @param now Clock in milliseconds.
     * @return A peer-bound challenge with a provisioning URI on first use.
     */

    private Object login(Input input, Identity identity, long now) {
        String password = input.optional("password", "", 72);
        if (password.isEmpty() || password.getBytes(StandardCharsets.UTF_8).length > 72) throw Problem.unauthorized();

        // Use the same bcrypt work for unknown names and non-admins.
        if (!BCrypt.verifyer().verify(password.toCharArray(), identity == null ? dummy : identity.password).verified || identity == null)
            throw Problem.unauthorized();

        if (pending.size() >= 2048) throw limited();

        String token = Factors.token();
        byte[] seed = identity.seed == null ? Factors.random(20) : null;
        pending.put(PlayerKeys.hash(token), new Challenge(identity.id, identity.name, identity.granted, PlayerKeys.hash(identity.password), input.ip,
                seed, now + 300_000));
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
        if (authEndpoint) sessionRate("PEER:" + input.ip);
        String authorization = input.authorization;
        if (!authorization.matches("Bearer [A-Za-z0-9_-]{43}")) throw Problem.unauthorized();

        long now = clock.millis();
        String hash = PlayerKeys.hash(authorization.substring(7));
        Principal principal = sql.queryOne("""
                SELECT a.id, a.name, r.role_name, s.token_hash FROM admin_sessions s
                JOIN admin_roles r ON s.account_id = r.account_id JOIN accounts a ON a.id = s.account_id
                WHERE s.token_hash = ? AND s.issued > ? AND s.touched > ?
                AND COALESCE(a.password_hash, r.password_hash) IS NOT NULL
                """, row -> new Principal(row.getLong(1), row.getString(2), Role.valueOf(row.getString(3)), row.getString(4)), hash, now - ABSOLUTE, now - IDLE);
        if (principal == null || !Factors.equal(principal.hash, hash)) throw Problem.unauthorized();

        input.actor = Long.toString(principal.id);
        if (authEndpoint) sessionRate("ACCOUNT:" + principal.id);
        if (touch) sql.update("UPDATE admin_sessions SET touched = ? WHERE token_hash = ?", now, hash);

        return principal;
    }

    /**
     * Bound authenticated session checks separately from password attempts.
     * @param key Namespaced peer or operator id.
     */

    private synchronized void sessionRate(String key) {
        long now = clock.millis();
        Attempts prior = rates.get(key);
        if (prior != null && prior.until <= now) rates.remove(key);

        rate(key, 1200, now);
    }

    void expire(Sql sql) {
        long now = clock.millis();
        sql.update("DELETE FROM admin_sessions WHERE issued <= ? OR touched <= ?", now - ABSOLUTE, now - IDLE);
    }

    /** Two limits per window, one for requests and one for failures. */

    private static final class Attempts {
        final long until;
        int requests;
        int failures;

        Attempts(long until) {
            this.until = until;
        }
    }

    /** Internal state never projected into an HTTP response. */

    private record Identity(long id, String name, String password, long granted, String seed, long step) {}

    /** A challenge is consumed even on a wrong code. */

    private record Challenge(long id, String username, long granted, String credential, String ip, byte[] seed, long until) {}

    /** Only explicit account fields leave the API. */

    record Principal(long id, String name, Role role, String hash) {
        Object me() {
            return Map.of("account", Map.of("id", id, "username", name), "role", role.wire(), "permissions", role.permissions());
        }
    }
}
