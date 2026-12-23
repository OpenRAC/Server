package com.openrac.api;

import com.openrac.net.packets.model.IpPrefix;
import io.netty.util.NetUtil;

import com.openrac.hub.admin.Policies;
import com.openrac.hub.database.Sql;
import com.openrac.identity.PlayerKeys;
import com.openrac.net.packets.model.Admin;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Durable decisions, distinct from live commands that require a region receipt. */

final class Moderation {
    private static final int WEEK = 7 * 24 * 3600;

    static Object operators(Input input, Sql sql, Auth.Principal actor) {
        actor.role().require(Role.Permission.MANAGE_MODERATORS);
        if (input.method.equals("GET")) return input.page(Operators.list(sql));

        boolean grant = !input.method.equals("DELETE");
        if (grant) input.fields("account", "role", "scopes", "expiresAt");
        else input.fields("account");

        long account = Input.id(input.body.has("account") && input.body.get("account").isJsonPrimitive() ? input.body.get("account").getAsString() : "");
        input.target = Long.toString(account);
        Role next = grant ? Role.parse(input.text("role", 16)) : null;
        input.reason = grant ? next.wire() : "REVOKE";
        Operators.change(sql, actor, account, next, null, Operators.parse(input));
        if (grant) input.retained = account;

        return Map.of("ok", true);
    }

    static Object settings(Input input, Sql sql, Role role) {
        Admin.Settings old = Policies.load(sql).settings();
        if (input.method.equals("GET")) return settings(old);

        role.require(Role.Permission.SETTINGS);
        input.fields("motd", "signupsOpen", "maintenance", "maintenanceMessage", "limits");
        if (input.body.isEmpty()) throw Problem.invalid();

        int players = old.maxPlayers();
        int rooms = old.maxRooms();
        if (input.body.has("limits")) {
            if (!input.body.get("limits").isJsonObject()) throw Problem.invalid();

            com.google.gson.JsonObject limits = input.body.getAsJsonObject("limits");
            if (limits.isEmpty() || !Set.of("maxPlayers", "maxRooms").containsAll(limits.keySet())) throw Problem.invalid();

            players = Input.number(limits, "maxPlayers", players, 0, 4096);
            rooms = Input.number(limits, "maxRooms", rooms, 0, 2048);
        }
        Admin.Settings next = new Admin.Settings(input.optional("motd", old.motd(), 256), input.flag("signupsOpen", old.signupsOpen()),
                input.flag("maintenance", old.maintenance()), input.optional("maintenanceMessage", old.maintenanceMessage(), 256), players, rooms);
        if (next.maintenance() && next.maintenanceMessage().isBlank()) throw Problem.invalid();

        sql.update("UPDATE admin_settings SET motd = ?, signups_open = ?, maintenance = ?, maintenance_message = ?, max_players = ?, max_rooms = ? WHERE id = 1",
                next.motd(), next.signupsOpen(), next.maintenance(), next.maintenanceMessage(), players, rooms);
        input.target = "LOBBY";
        input.reason = String.join(",", input.body.keySet());
        return settings(next);
    }

    /**
     * @param settings Effective policy.
     * @return The public lobby settings and nested limits.
     */

    private static Object settings(Admin.Settings settings) {
        return Map.of("motd", settings.motd(), "maintenance", settings.maintenance(), "maintenanceMessage", settings.maintenanceMessage(),
                "signupsOpen", settings.signupsOpen(), "limits", Map.of("maxPlayers", settings.maxPlayers(), "maxRooms", settings.maxRooms()));
    }

    static Object player(Input input, Sql sql, Auth.Principal actor, boolean note) {
        actor.role().require(note ? Role.Permission.NOTES : Role.Permission.MUTE);
        long account = Input.id(input.parts[1]);
        input.target = Long.toString(account);
        requirePlayer(sql, account);
        long now = System.currentTimeMillis();
        AdminService.target(sql, actor, account);
        if (note) {
            input.fields("note");
            sql.update("INSERT INTO player_notes(account_id, actor, issued, note) VALUES (?, ?, ?, ?)", account, actor.id(), now, input.text("note", 2048));
            return Map.of("ok", true);
        }
        input.fields("duration", "chat", "voice", "reason");
        input.reason = input.optional("reason", "", 512);
        boolean chat = input.flag("chat", true);
        boolean voice = input.flag("voice", true);
        int duration = Input.number(input.body, "duration", 0, 1, 31_536_000);
        if (duration == 0 || !chat && !voice) throw Problem.invalid();

        String id = UUID.randomUUID().toString();
        long expires = now + duration * 1000L;
        String next = id;
        for (String scope : scopes(sql, actor)) {
            mute(sql, next, account, chat, voice, input.reason, actor.id(), now, expires, scope);
            next = UUID.randomUUID().toString();
        }
        return Map.of("id", id, "expiresAt", Instant.ofEpochMilli(expires).toString());
    }

    /** Scoped staff can issue restrictions only on their selected registrations. */

    private static List<String> scopes(Sql sql, Auth.Principal actor) {
        Operators.Policy policy = Operators.policy(sql, actor.id());
        return policy.global() ? List.of("") : policy.selected();
    }

    static Object ban(Input input, Sql sql, Auth.Principal actor) {
        actor.role().require(Role.Permission.BAN);
        input.fields("target", "value", "duration", "permanent", "reason");
        input.reason = input.text("reason", 512);
        String target = input.text("target", 16).toUpperCase(Locale.ROOT);
        String subject = input.text("value", 64);
        switch (target) {
            case "ACCOUNT" -> {
                input.retained = Input.id(subject);
                requirePlayer(sql, input.retained);
                AdminService.target(sql, actor, input.retained);
            }
            case "DEVICE" -> {
                actor.role().require(Role.Permission.PERSONAL_DATA);
                if (!PlayerKeys.valid(subject)) throw Problem.invalid();
            }
            case "IP_PREFIX" -> {
                actor.role().require(Role.Permission.MANAGE_ADMINS);
                try {
                    subject = IpPrefix.canonical(subject);
                } catch (IllegalArgumentException invalid) {
                    throw Problem.invalid();
                }
            }
            case "PLAYER_KEY" -> {
                Long account = sql.queryOne("SELECT id FROM accounts WHERE player_key = ?", row -> row.getLong(1), subject);
                if (account != null) AdminService.target(sql, actor, account);
                if (!PlayerKeys.valid(subject)) throw Problem.invalid();
            }
            case "IP" -> subject = address(subject);
            default -> throw Problem.invalid();
        }
        boolean permanent = input.flag("permanent", false);
        if (permanent == input.body.has("duration")) throw Problem.invalid();

        int duration = Input.number(input.body, "duration", 0, 1, Integer.MAX_VALUE);
        if (permanent || duration > WEEK) actor.role().require(Role.Permission.BAN_PERMANENT);

        String id = UUID.randomUUID().toString();
        input.target = Set.of("IP", "IP_PREFIX", "DEVICE").contains(target) ? id : subject;
        long now = System.currentTimeMillis();
        long expires = permanent ? Long.MAX_VALUE : now + duration * 1000L;
        String next = id;
        for (String scope : scopes(sql, actor)) {
            ban(sql, next, target, subject, input.reason, actor.id(), now, expires, scope);
            next = UUID.randomUUID().toString();
        }
        return sql.queryOne("SELECT * FROM bans WHERE id = ?", Moderation::banRow, id);
    }

    /**
     * Reject moderation records for absent accounts.
     * @param sql Mutation transaction.
     * @param account Target hub id.
     */

    static void requirePlayer(Sql sql, long account) {
        if (sql.queryOne("SELECT id FROM accounts WHERE id = ?", row -> row.getLong(1), account) == null) throw Problem.missing();
    }

    static void ban(Sql tx, String id, String type, String subject, String reason, long actor, long now, long expires, String scope) {
        tx.update("INSERT INTO bans(id,target,subject,reason,actor,issued,expires,server_scope) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                id, type, subject, reason, actor, now, expires, scope);
    }

    static void mute(Sql tx, String id, long account, boolean chat, boolean voice, String reason, long actor, long now, long expires, String scope) {
        tx.update("INSERT INTO mutes(id,account_id,chat,voice,reason,actor,issued,expires,server_scope) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, account, chat, voice, reason, actor, now, expires, scope);
    }

    static String address(String literal) {
        byte[] bytes = NetUtil.createByteArrayFromIpAddressString(literal);
        // Parse numeric literals only. No DNS resolution is permitted.
        if (bytes == null || literal.contains("%") || literal.contains("[")) throw Problem.invalid();

        try {
            return InetAddress.getByAddress(bytes).getHostAddress();
        } catch (UnknownHostException invalid) {
            throw Problem.invalid();
        }
    }

    static Object revoke(Input input, Sql sql, Auth.Principal actor) {
        actor.role().require(Role.Permission.BAN);
        input.fields("reason");
        input.reason = input.text("reason", 512);
        input.target = input.parts[1];
        Long duration = sql.queryOne("SELECT expires - issued FROM bans WHERE id = ? AND revoked IS NULL", row -> row.getLong(1), input.target);
        if (duration == null) throw Problem.missing();

        Operators.policy(sql, actor.id()).require(sql.queryOne("SELECT server_scope FROM bans WHERE id = ?", row -> row.getString(1), input.target));
        if (duration > WEEK * 1000L) actor.role().require(Role.Permission.BAN_PERMANENT);

        sql.update("UPDATE bans SET revoked = ? WHERE id = ?", System.currentTimeMillis(), input.target);
        return Map.of("ok", true);
    }

    static Map<String, Object> banRow(ResultSet row) throws SQLException {
        long expires = row.getLong("expires");
        Map<String, Object> ban = new LinkedHashMap<>();
        ban.put("id", row.getString("id"));
        ban.put("scope", row.getString("server_scope"));
        ban.put("target", row.getString("target").toLowerCase(Locale.ROOT));
        ban.put("value", row.getString("subject"));
        ban.put("actor", row.getLong("actor"));
        ban.put("reason", row.getString("reason"));
        ban.put("issuedAt", Instant.ofEpochMilli(row.getLong("issued")).toString());
        ban.put("permanent", expires == Long.MAX_VALUE);
        if (expires != Long.MAX_VALUE) ban.put("expiresAt", Instant.ofEpochMilli(expires).toString());
        if (row.getObject("revoked") != null) ban.put("revokedAt", Instant.ofEpochMilli(row.getLong("revoked")).toString());

        return ban;
    }

    static Object audit(Input input, Sql sql) {
        input.query("actor", "action", "target", "from");
        String actor = input.get("actor");
        String action = input.get("action");
        String target = input.get("target");
        // Reading addresses appends a reveal. Seek below the last visible id.
        long before = input.get("cursor").isEmpty() ? Long.MAX_VALUE : Input.id(input.get("cursor"));
        int limit = input.limit();
        List<Map<String, Object>> rows = sql.queryAll("""
                SELECT * FROM admin_audit WHERE (? = '' OR actor = ?) AND (? = '' OR action = ?) AND (? = '' OR target = ?) AND happened >= ?
                AND id < ? ORDER BY id DESC LIMIT ?
                """, Moderation::auditRow, actor, actor, action, action, target, target, input.time("from", 0), before, limit + 1);
        if (rows.size() <= limit) return Map.of("items", rows);

        return Map.of("items", rows.subList(0, limit), "nextCursor", rows.get(limit - 1).get("id").toString());
    }

    static Map<String, Object> auditRow(ResultSet row) throws SQLException {
        return Map.of("id", row.getLong("id"), "actor", row.getString("actor"), "action", row.getString("action"), "target", row.getString("target"),
                "reason", row.getString("reason"), "result", row.getString("result"), "clientIp", row.getString("client_ip"),
                "time", Instant.ofEpochMilli(row.getLong("happened")).toString());
    }
}
