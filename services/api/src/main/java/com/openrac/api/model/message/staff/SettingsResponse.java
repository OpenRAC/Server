package com.openrac.api.model.message.staff;

import com.openrac.api.model.message.MessageResponse;

/**
 * The network's settings.
 * @param motd What players read in the lobby.
 * @param maintenance Whether new players are turned away.
 * @param maintenanceMessage What they read then.
 * @param signupsOpen Whether new accounts may register.
 * @param limits How full the network may get.
 */

public record SettingsResponse(String motd, boolean maintenance, String maintenanceMessage, boolean signupsOpen, Limits limits)
        implements MessageResponse {
    /**
     * @param maxPlayers The most players, zero for no limit.
     * @param maxRooms The most rooms, zero for no limit.
     */

    public record Limits(int maxPlayers, int maxRooms) {}
}
