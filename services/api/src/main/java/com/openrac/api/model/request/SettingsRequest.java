package com.openrac.api.model.request;

import com.openrac.api.net.http.ApiException;
import com.openrac.api.net.http.RequestBody;
import com.openrac.api.system.constants.SettingsConstants;
import com.openrac.common.net.packets.model.policy.ServerSettings;

import java.util.Objects;

/**
 * The network settings to change. Whatever is null stays as it is.
 * @param motd What players read when they connect.
 * @param signupsOpen Whether new accounts can be made.
 * @param maintenance Whether only staff may play.
 * @param maintenanceMessage What everyone else is told meanwhile.
 * @param maxPlayers The most players on the network, zero for no limit.
 * @param maxRooms The most rooms on the network, zero for no limit.
 */

public record SettingsRequest(String motd, Boolean signupsOpen, Boolean maintenance, String maintenanceMessage, Integer maxPlayers, Integer maxRooms) {
    private static final String LIMITS = "limits";

    /**
     * @param body A decoded body.
     * @return The changes, of which there is at least one.
     */

    public static SettingsRequest parse(RequestBody body) {
        body.requireOnly("motd", "signupsOpen", "maintenance", "maintenanceMessage", LIMITS);
        // An empty change would only clutter the audit.
        if (body.isEmpty()) throw ApiException.invalid();

        RequestBody limits = body.has(LIMITS) ? body.getObject(LIMITS) : null;
        if (limits != null) {
            limits.requireOnly("maxPlayers", "maxRooms");
            if (limits.isEmpty()) throw ApiException.invalid();
        }
        return new SettingsRequest(body.getText("motd", null, SettingsConstants.MAX_MESSAGE_LENGTH), readFlag(body, "signupsOpen"),
                readFlag(body, "maintenance"), body.getText("maintenanceMessage", null, SettingsConstants.MAX_MESSAGE_LENGTH),
                readLimit(limits, "maxPlayers", SettingsConstants.MAX_PLAYERS), readLimit(limits, "maxRooms", SettingsConstants.MAX_ROOMS));
    }

    /**
     * @param body A decoded body.
     * @param name A flag.
     * @return Its value, or null when it was not sent.
     */

    private static Boolean readFlag(RequestBody body, String name) {
        return body.has(name) ? body.getFlag(name, false) : null;
    }

    /**
     * @param limits The limits that were sent, or null.
     * @param name One of them.
     * @param max The most it may be.
     * @return Its value, or null when it was not sent.
     */

    private static Integer readLimit(RequestBody limits, String name, int max) {
        return limits != null && limits.has(name) ? limits.getNumber(name, 0, 0, max) : null;
    }

    /**
     * @param current The settings in force.
     * @return They with these changes.
     */

    public ServerSettings applyTo(ServerSettings current) {
        return new ServerSettings(Objects.requireNonNullElse(motd, current.motd()), Objects.requireNonNullElse(signupsOpen, current.signupsOpen()),
                Objects.requireNonNullElse(maintenance, current.maintenance()),
                Objects.requireNonNullElse(maintenanceMessage, current.maintenanceMessage()),
                Objects.requireNonNullElse(maxPlayers, current.maxPlayers()), Objects.requireNonNullElse(maxRooms, current.maxRooms()));
    }
}
