package com.openrac.api;

import com.openrac.hub.database.Sql;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Centralizes role hierarchy, session invalidation and the append-only audit. */

final class Operators {
    static void lock(Sql sql) {
        // Serialize enrollment, role changes and the last-owner check across processes.
        sql.queryOne("SELECT id FROM admin_settings WHERE id = 1 FOR UPDATE", row -> row.getInt(1));
    }

    static void audit(Sql sql, String actor, String action, String target, String reason, String result, String ip) {
        sql.update("INSERT INTO admin_audit(happened, actor, action, target, reason, result, client_ip) VALUES (?, ?, ?, ?, ?, ?, ?)",
                System.currentTimeMillis(), actor, action, target, reason, result, ip);
    }

    static List<Map<String, Object>> list(Sql sql) {
        return sql.queryAll("""
                SELECT a.id, a.name, r.role_name, p.scopes, p.expires FROM admin_roles r JOIN accounts a ON a.id = r.account_id
                LEFT JOIN staff_policy p ON p.account_id = r.account_id
                WHERE p.expires IS NULL OR p.expires = 0 OR p.expires > ? ORDER BY a.id
                """, row -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("account", row.getLong(1));
            item.put("username", row.getString(2));
            item.put("role", Role.valueOf(row.getString(3)).wire());
            new Policy(row.getString(4), row.getLong(5)).describe(item);
            return item;
        }, System.currentTimeMillis());
    }

    static long resolve(Sql sql, String account) {
        // Prefer a named account on the host, including all-digit names.
        Long id = sql.queryOne("SELECT id FROM accounts WHERE lower(name) = lower(?)", row -> row.getLong(1), account);
        if (id == null && account.matches("[1-9][0-9]{0,17}")) id = Input.id(account);

        if (id == null) throw Problem.missing();

        return id;
    }

    static void change(Sql sql, Auth.Principal actor, long id, Role next, String passwordHash) {
        change(sql, actor, id, next, passwordHash, null);
    }

    /** Keep existing panel-only grants separate until explicitly reassigned. */

    static void change(Sql sql, Auth.Principal actor, long id, Role next, String passwordHash, Policy policy) {
        Role old = sql.queryOne("SELECT role_name FROM admin_roles WHERE account_id = ?", row -> Role.valueOf(row.getString(1)), id);
        int owners = sql.queryOne("""
                SELECT count(*) FROM admin_roles r LEFT JOIN staff_policy p ON p.account_id = r.account_id
                WHERE r.role_name = 'OWNER' AND (p.account_id IS NULL OR (p.expires = 0 AND p.scopes = ''))
                """, row -> row.getInt(1));
        if (actor != null) {
            actor.role().require(Role.Permission.MANAGE_MODERATORS);
            // A moderator manager cannot edit peers, superiors or their own role.
            if (owners == 0 || actor.id() == id) throw Problem.forbidden();

            if (old == Role.ADMIN || old == Role.OWNER || next == Role.ADMIN || next == Role.OWNER) actor.role().require(Role.Permission.MANAGE_ADMINS);
        }
        Policy prior = policy(sql, id);
        // An expiring or regional owner cannot rescue the last permanent owner.
        if (old == Role.OWNER && prior.global() && prior.expires == 0 && owners == 1 &&
                (next != Role.OWNER || policy != null && (!policy.global() || policy.expires != 0)))
            throw new Problem(409, "LAST_OWNER", "Grant another permanent owner first.");

        if (next == null && old == null) throw Problem.missing();

        Moderation.requirePlayer(sql, id);
        sql.update("DELETE FROM staff_policy WHERE account_id = ?", id);
        sql.update("DELETE FROM admin_sessions WHERE account_id = ?", id);
        if (next == null) sql.update("DELETE FROM admin_roles WHERE account_id = ?", id);
        else if (old == null) sql.update("INSERT INTO admin_roles VALUES (?, ?, ?, ?)", id, next.name(), passwordHash, System.currentTimeMillis());
        else sql.update("UPDATE admin_roles SET role_name = ?, password_hash = COALESCE(?, password_hash), granted_at = ? WHERE account_id = ?",
                    next.name(), passwordHash, System.currentTimeMillis(), id);

        // Only an explicit appointment confers gameplay rights.
        if (next != null && policy != null) sql.update("INSERT INTO staff_policy VALUES (?, ?, ?)", id, policy.scopes, policy.expires);

        Policy saved = next == null ? prior : policy == null ? Policy.all : policy;
        sql.update("INSERT INTO staff_history(account_id, actor, role_name, scopes, expires, happened) VALUES (?, ?, ?, ?, ?, ?)",
                id, actor == null ? "HOST" : Long.toString(actor.id()), next == null ? null : next.name(), saved.scopes, saved.expires, System.currentTimeMillis());
    }

    /** An omitted end date clears a prior expiry. */

    static Policy parse(Input input) {
        List<String> scopes = new java.util.ArrayList<>();
        if (input.body.has("scopes")) {
            if (!input.body.get("scopes").isJsonArray()) throw Problem.invalid();

            input.body.getAsJsonArray("scopes").forEach(item -> scopes.add(item.getAsString()));
        }

        long expires = 0;
        if (input.body.has("expiresAt")) {
            try {
                expires = Instant.parse(input.text("expiresAt", 40)).toEpochMilli();
                if (expires <= System.currentTimeMillis()) throw Problem.invalid();
            } catch (DateTimeParseException | ArithmeticException malformed) {
                throw Problem.invalid();
            }
        }
        return new Policy(String.join(",", scopes), expires);
    }

    /** Legacy administrators retain panel access. */

    static Policy policy(Sql sql, long account) {
        Policy result = sql.queryOne("SELECT scopes, expires FROM staff_policy WHERE account_id = ?",
                row -> new Policy(row.getString(1), row.getLong(2)), account);
        return result == null ? Policy.all : result;
    }

    /** Role history survives revocation and account deletion. */

    static Object history(Sql sql, Input input, Auth.Principal actor) {
        actor.role().require(Role.Permission.MANAGE_MODERATORS);
        return input.slice(sql.queryAll("SELECT * FROM staff_history WHERE account_id = ? ORDER BY id DESC LIMIT ? OFFSET ?", row -> {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("account", row.getLong("account_id"));
            result.put("actor", row.getString("actor"));
            result.put("at", Dashboard.iso(row.getLong("happened")));
            String role = row.getString("role_name");
            result.put("action", role == null ? "revoke" : "grant");
            if (role != null) result.put("role", Role.valueOf(role).wire());

            new Policy(row.getString("scopes"), row.getLong("expires")).describe(result);
            return result;
        }, Input.id(input.target), input.limit() + 1, input.offset()));
    }

    /** An empty list means all official servers. */

    record Policy(String scopes, long expires) {
        private static final Policy all = new Policy("", 0);

        Policy {
            if (scopes == null) scopes = "";
        }

        boolean global() {
            return scopes.isEmpty();
        }

        List<String> selected() {
            return global() ? List.of() : List.of(scopes.split(","));
        }

        void require(String scope) {
            if (!global() && !selected().contains(scope) || expires > 0 && System.currentTimeMillis() >= expires) throw Problem.forbidden();
        }

        void describe(Map<String, Object> item) {
            item.put("scopes", selected());
            if (expires > 0) item.put("expiresAt", Dashboard.iso(expires));
        }
    }
}
