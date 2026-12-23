package com.openrac.server.net.packets.hub.out;

import com.openrac.common.net.packets.out.HubPacket;
import com.openrac.server.controllers.PartyController;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.net.discovery.ServerListing;

/**
 * HUB STATUS: the heartbeat, with this server's player and party counts.
 */

public final class StatusPacket extends HubPacket {
    /**
     * Counts the players and parties as they are now.
     * @param detailed Whether the hub also reads what the server browser shows.
     */

    public StatusPacket(boolean detailed) {
        super(SessionController.getCount(), PartyController.getCount());

        // An older hub refuses a longer heartbeat.
        if (detailed) ServerListing.createDetails().write(this);
    }
}
