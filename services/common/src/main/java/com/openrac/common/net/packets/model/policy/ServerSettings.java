package com.openrac.common.net.packets.model.policy;

/**
 * Lobby settings applied on the next admission or room creation.
 * @param motd The message of the day, empty for none.
 * @param signupsOpen Whether new names may register.
 * @param maintenance Whether only staff may come in.
 * @param maintenanceMessage What everybody else is told meanwhile.
 * @param maxPlayers The most players per server, zero for the server's own limit.
 * @param maxRooms The most rooms per server, zero for the server's own limit.
 */

public record ServerSettings(String motd, boolean signupsOpen, boolean maintenance, String maintenanceMessage, int maxPlayers, int maxRooms) {
    public static final ServerSettings defaults = new ServerSettings("", true, false, "", 0, 0);
}
