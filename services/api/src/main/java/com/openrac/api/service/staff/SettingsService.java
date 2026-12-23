package com.openrac.api.service.staff;

import com.openrac.api.model.message.staff.SettingsResponse;
import com.openrac.api.model.request.SettingsRequest;
import com.openrac.api.net.http.ApiException;
import com.openrac.common.database.Sql;
import com.openrac.common.database.settings.SettingsDao;
import com.openrac.common.net.packets.model.policy.ServerSettings;

/**
 * The settings every server of the network follows.
 */

public final class SettingsService {
    /**
     * @param sql The request's transaction.
     * @return The settings in force.
     */

    public SettingsResponse getSettings(Sql sql) {
        return describe(new SettingsDao(sql).find());
    }

    /**
     * @param sql The request's transaction.
     * @param request What to change.
     * @return The settings from now on.
     */

    public SettingsResponse update(Sql sql, SettingsRequest request) {
        SettingsDao settings = new SettingsDao(sql);
        ServerSettings updated = request.applyTo(settings.find());
        // Players who are kept out must learn why.
        if (updated.maintenance() && updated.maintenanceMessage().isBlank()) throw ApiException.invalid();

        settings.update(updated);
        return describe(updated);
    }

    /**
     * @param settings The network's settings.
     * @return They as staff see them.
     */

    private static SettingsResponse describe(ServerSettings settings) {
        return new SettingsResponse(settings.motd(), settings.maintenance(), settings.maintenanceMessage(), settings.signupsOpen(),
                new SettingsResponse.Limits(settings.maxPlayers(), settings.maxRooms()));
    }
}
