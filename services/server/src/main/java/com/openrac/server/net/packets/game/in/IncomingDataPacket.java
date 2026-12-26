package com.openrac.server.net.packets.game.in;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.server.controllers.ForwardController;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;

/**
 * Reads game data that follows the party's links, which the server never looks into.
 */

public class IncomingDataPacket extends IncomingPacket {
    /**
     * Creates the packet, limited like game data.
     */

    public IncomingDataPacket() {
        super(true, Connection::getDataLimit);
    }

    /**
     * Forwards the data to one member or to every other.
     * @param connection The connection that sent the data.
     * @param payload The data packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        ForwardController.forward(connection.getSession(), payload.readInt(), payload.readRemainingBytes());
    }
}
