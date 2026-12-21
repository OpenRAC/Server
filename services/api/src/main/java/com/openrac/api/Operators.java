package com.openrac.api;

import com.openrac.hub.database.Sql;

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
        return sql.queryAll("SELECT a.id, a.name, r.role_name FROM admin_roles r JOIN accounts a ON a.id = r.account_id ORDER BY a.id",
                row -> Map.of("account", row.getLong(1), "username", row.getString(2), "role", Role.valueOf(row.getString(3)).wire()));
    }

    static long resolve(Sql sql, String account) {
        // Prefer a named account on the host, including all-digit names.
        Long id = sql.queryOne("SELECT id FROM accounts WHERE lower(name) = lower(?)", row -> row.getLong(1), account);
        if (id == null && account.matches("[1-9][0-9]{0,17}")) id = Input.id(account);

        if (id == null) throw Problem.missing();

        return id;
    }

    static void change(Sql sql, Auth.Principal actor, long id, Role next, String passwordHash) {
        Role old = sql.queryOne("SELECT role_name FROM admin_roles WHERE account_id = ?", row -> Role.valueOf(row.getString(1)), id);
        int owners = sql.queryOne("SELECT count(*) FROM admin_roles WHERE role_name = 'OWNER'", row -> row.getInt(1));
        if (actor != null) {
            actor.role().require(Role.Permission.MANAGE_MODERATORS);
            // A moderator manager cannot edit peers, superiors or their own role.
            if (owners == 0 || actor.id() == id) throw Problem.forbidden();

            if (old == Role.ADMIN || old == Role.OWNER || next == Role.ADMIN || next == Role.OWNER) actor.role().require(Role.Permission.MANAGE_ADMINS);
        }
        if (old == Role.OWNER && next != Role.OWNER && owners == 1) throw new Problem(409, "LAST_OWNER", "Grant another owner first.");

        if (next == null && old == null) throw Problem.missing();

        Boolean password = sql.queryOne("SELECT password_hash IS NOT NULL FROM accounts WHERE id = ?", row -> row.getBoolean(1), id);
        if (password == null) throw Problem.missing();

        if (next != null && !password && old == null && passwordHash == null)
            throw new Problem(409, "HOST_PASSWORD_REQUIRED", "Provision a key-only account on the hub host first.");

        sql.update("DELETE FROM admin_sessions WHERE account_id = ?", id);
        if (next == null) sql.update("DELETE FROM admin_roles WHERE account_id = ?", id);
        else if (old == null) sql.update("INSERT INTO admin_roles VALUES (?, ?, ?, ?)", id, next.name(), passwordHash, System.currentTimeMillis());
        else sql.update("UPDATE admin_roles SET role_name = ?, password_hash = COALESCE(?, password_hash), granted_at = ? WHERE account_id = ?",
                    next.name(), passwordHash, System.currentTimeMillis(), id);
    }
}
