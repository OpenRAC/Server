package com.openrac.server.net.packets.game.out;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.servers.ServerDetails;
import com.openrac.common.system.constants.StatusConstants;
import com.openrac.server.system.constants.RegionConstants;

/**
 * STATUS, second version: what the server browser shows of this server.
 */

public final class BrowserStatusPacket extends OutgoingPacket {
    /**
     * @param players The players online.
     * @param rooms The open rooms.
     * @param details The rest of the row.
     */

    public BrowserStatusPacket(int players, int rooms, ServerDetails details) {
        super(Packets.STATUS.ordinal(), StatusConstants.DETAILS_VERSION);

        writeString(RegionConstants.SERVER_NAME);
        writeString(RegionConstants.REGION.name());
        writeInt(players);
        writeInt(rooms);
        details.write(this);
    }
}
