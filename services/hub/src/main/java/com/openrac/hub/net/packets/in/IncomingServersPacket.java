package com.openrac.hub.net.packets.in;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.system.constants.StatusConstants;
import com.openrac.hub.controllers.ListingController;
import com.openrac.hub.net.Connection;
import com.openrac.hub.net.packets.model.IncomingPacket;
import com.openrac.hub.system.constants.ConnectionConstants;

/**
 * Starts a client's watch on the server list.
 */

public class IncomingServersPacket extends IncomingPacket {
    /**
     * Creates the packet; only an introduced connection may ask.
     */

    public IncomingServersPacket() {
        super(true);
    }

    /**
     * Reads the opcode and runs it.
     * @param connection The connection that asked.
     * @param payload The servers packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        // Servers have no use for the list.
        if (!connection.isGuest(Packets.SERVERS)) return;

        // Only WATCH comes from a client. The family waits for filters.
        if (Opcodes.Servers.get(payload.readUnsignedByte()) != Opcodes.Servers.WATCH) {
            connection.reject("sent an invalid servers opcode");
            return;
        }

        // No list is filtered by family yet, so only check it.
        if (payload.size() > 0) payload.readStrictString(ConnectionConstants.MAX_FAMILY_FILTER_LENGTH);

        boolean extended = payload.size() == 1 && payload.readUnsignedByte() == StatusConstants.DETAILS_VERSION;

        // An unknown trailer means a client this hub does not know.
        if (payload.size() != 0) {
            connection.reject("sent an invalid watch");
            return;
        }

        ListingController.watch(connection.getChannel(), extended);
    }
}
