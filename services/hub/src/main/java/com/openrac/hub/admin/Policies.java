package com.openrac.hub.admin;

import com.openrac.net.packets.model.Roles;
import com.openrac.hub.database.Sql;
import com.openrac.hub.moderation.banlist.ListPolicy;
import com.openrac.identity.PlayerKeys;
import com.openrac.net.packets.model.Admin;

import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Loads enforcement state on hub startup and after administrative mutations. */

public final class Policies {
    /**
     * @param sql Shared administrative schema.
     * @return Active restrictions and the current lobby configuration.
     */

    public static Admin.Policy load(Sql sql) {
        return command(sql).policy();
    }

    /**
     * @param sql Shared administrative schema.
     * @return One full replacement, with publication deadlines from those same list revisions.
     */

    public static Admin.Command command(Sql sql) {
        return command(sql, false);
    }

    /** @param sql Policy source. @param memory Whether the hub lacks SQL. @return Hub policy. */

    public static Admin.Command command(Sql sql, boolean memory) {
        long now = System.currentTimeMillis();
        List<Admin.Rule> rules = new ArrayList<>(sql.queryAll("SELECT target, subject, expires, server_scope, actor, reason FROM bans WHERE revoked IS NULL AND expires > ?",
                row -> new Admin.Rule(PlayerKeys.hash(row.getString(1) + ":" + row.getString(2)), row.getLong(3), true, false, false, row.getString(4),
                        row.getString(1).equals("IP_PREFIX") ? Integer.parseInt(row.getString(2).split("/")[1]) : 0, "Admin #" + row.getLong(5), row.getString(6), ""), now));
        rules.addAll(sql.queryAll("SELECT account_id, expires, chat, voice, server_scope, actor, reason FROM mutes WHERE expires > ?",
                row -> new Admin.Rule(PlayerKeys.hash("ACCOUNT:" + row.getLong(1)), row.getLong(2), false, row.getBoolean(3), row.getBoolean(4), row.getString(5), 0, "Admin #" + row.getLong(6), row.getString(7), ""), now));
        // A region can verify a root before its name replica catches up.
        rules.addAll(sql.queryAll("""
                SELECT a.player_key, b.expires, b.server_scope, b.actor, b.reason FROM bans b JOIN accounts a ON CAST(a.id AS VARCHAR) = b.subject
                WHERE b.target = 'ACCOUNT' AND a.player_key IS NOT NULL AND b.revoked IS NULL AND b.expires > ?
                """, row -> new Admin.Rule(PlayerKeys.hash("PLAYER_KEY:" + row.getString(1)), row.getLong(2), true, false, false, row.getString(3), 0, "Admin #" + row.getLong(4), row.getString(5), ""), now));
        rules.addAll(sql.queryAll("""
                SELECT a.player_key, m.expires, m.chat, m.voice, m.server_scope, m.actor, m.reason FROM mutes m JOIN accounts a ON a.id = m.account_id
                WHERE a.player_key IS NOT NULL AND m.expires > ?
                """, row -> new Admin.Rule(PlayerKeys.hash("PLAYER_KEY:" + row.getString(1)), row.getLong(2), false, row.getBoolean(3), row.getBoolean(4), row.getString(5), 0, "Admin #" + row.getLong(6), row.getString(7), ""), now));
        String candidates = ListPolicy.append(sql, now, rules);
        Admin.Settings settings = sql.queryOne("SELECT motd, signups_open, maintenance, maintenance_message, max_players, max_rooms FROM admin_settings WHERE id = 1",
                row -> new Admin.Settings(row.getString(1), row.getBoolean(2), row.getBoolean(3), row.getString(4), row.getInt(5), row.getInt(6)));
        Map<String, Roles> protections = new HashMap<>();
        List<Admin.Grant> grants = new ArrayList<>(sql.queryAll("SELECT server_scope, account_id, role_name FROM server_roles",
                row -> new Admin.Grant(row.getString(1), row.getLong(2), Roles.valueOf(row.getString(3)))));
        sql.queryAll("""
                SELECT r.account_id, r.role_name, p.scopes, p.expires FROM admin_roles r
                LEFT JOIN staff_policy p ON p.account_id = r.account_id
                WHERE r.role_name <> 'VIEWER' AND (p.expires IS NULL OR p.expires = 0 OR p.expires > ?)
                """, row -> {
            long id = row.getLong(1);
            Roles role = Roles.valueOf(row.getString(2));
            String scopes = row.getString(3);
            // An existing panel-only operator has no gameplay appointment.
            if (scopes == null) protections.put(PlayerKeys.hash("ACCOUNT:" + id), role);
            else for (String scope : scopes.split(",", -1)) grants.add(new Admin.Grant(scope, id, role, row.getLong(4)));

            return id;
        }, now);
        // Include viewers, old bans and indirect sanctions even without active restrictions.
        Set<Long> retained = memory ? Set.copyOf(sql.queryAll("""
                SELECT a.id FROM accounts a JOIN web_credentials w ON w.account_id = a.id
                WHERE a.player_key IS NULL AND (
                    EXISTS (SELECT 1 FROM admin_roles WHERE account_id = a.id)
                    OR EXISTS (SELECT 1 FROM server_roles WHERE account_id = a.id)
                    OR EXISTS (SELECT 1 FROM bans WHERE target = 'ACCOUNT' AND subject = CAST(a.id AS VARCHAR))
                    OR EXISTS (SELECT 1 FROM sanction_accounts WHERE account_id = a.id)
                    OR EXISTS (SELECT 1 FROM verified_rankings WHERE account_id = a.id))
                """, row -> row.getLong(1))) : Set.of();
        Admin.Policy policy = new Admin.Policy(settings, rules, List.copyOf(grants), Map.copyOf(protections), retained);
        return new Admin.Command(0, Admin.Action.POLICY, 0, "", 0, candidates, policy);
    }
}
