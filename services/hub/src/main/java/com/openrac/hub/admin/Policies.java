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
        sql.queryAll("SELECT account_id, role_name FROM admin_roles WHERE role_name IN ('OWNER', 'ADMIN', 'MODERATOR')",
                row -> Map.entry(PlayerKeys.hash("ACCOUNT:" + row.getLong(1)), "OWNER".equals(row.getString(2)) ? Roles.OWNER : Roles.ADMIN))
                .forEach(entry -> protections.put(entry.getKey(), entry.getValue()));
        Admin.Policy policy = new Admin.Policy(settings, rules, sql.queryAll("SELECT server_scope, account_id, role_name FROM server_roles",
                row -> new Admin.Grant(row.getString(1), row.getLong(2), Roles.valueOf(row.getString(3)))), Map.copyOf(protections));
        return new Admin.Command(0, Admin.Action.POLICY, 0, "", 0, candidates, policy);
    }
}
