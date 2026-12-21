package com.openrac.hub.admin;

import com.openrac.hub.database.Sql;
import com.openrac.identity.PlayerKeys;
import com.openrac.net.packets.model.Admin;

import java.util.ArrayList;
import java.util.List;

/** Loads enforcement state on hub startup and after administrative mutations. */

public final class Policies {
    /**
     * @param sql Shared administrative schema.
     * @return Active restrictions and the current lobby configuration.
     */

    public static Admin.Policy load(Sql sql) {
        long now = System.currentTimeMillis();
        List<Admin.Rule> rules = new ArrayList<>(sql.queryAll("SELECT target, subject, expires FROM bans WHERE revoked IS NULL AND expires > ?",
                row -> new Admin.Rule(PlayerKeys.hash(row.getString(1) + ":" + row.getString(2)), row.getLong(3), true, false, false), now));
        rules.addAll(sql.queryAll("SELECT account_id, expires, chat, voice FROM mutes WHERE expires > ?",
                row -> new Admin.Rule(PlayerKeys.hash("ACCOUNT:" + row.getLong(1)), row.getLong(2), false, row.getBoolean(3), row.getBoolean(4)), now));
        Admin.Settings settings = sql.queryOne("SELECT motd, signups_open, maintenance, maintenance_message, max_players, max_rooms FROM admin_settings WHERE id = 1",
                row -> new Admin.Settings(row.getString(1), row.getBoolean(2), row.getBoolean(3), row.getString(4), row.getInt(5), row.getInt(6)));
        return new Admin.Policy(settings, rules);
    }
}
