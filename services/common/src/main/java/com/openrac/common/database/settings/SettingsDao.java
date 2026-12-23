package com.openrac.common.database.settings;

import com.openrac.common.database.Sql;
import com.openrac.common.net.packets.model.policy.ServerSettings;

/**
 * The admin_settings table, which holds one row.
 */

public final class SettingsDao {
    private final Sql sql;

    /**
     * @param sql The transaction, or the pool for reads.
     */

    public SettingsDao(Sql sql) {
        this.sql = sql;
    }

    /**
     * @return The network's settings.
     */

    public ServerSettings find() {
        return sql.queryOne("SELECT motd, signups_open, maintenance, maintenance_message, max_players, max_rooms FROM admin_settings WHERE id = 1",
                row -> new ServerSettings(row.getString(1), row.getBoolean(2), row.getBoolean(3), row.getString(4), row.getInt(5), row.getInt(6)));
    }

    /**
     * @param settings What replaces the current settings.
     */

    public void update(ServerSettings settings) {
        sql.update("UPDATE admin_settings SET motd = ?, signups_open = ?, maintenance = ?, maintenance_message = ?, max_players = ?, max_rooms = ? WHERE id = 1",
                settings.motd(), settings.signupsOpen(), settings.maintenance(), settings.maintenanceMessage(), settings.maxPlayers(), settings.maxRooms());
    }
}
