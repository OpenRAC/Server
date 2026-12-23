package com.openrac.server.net.packets.game.in;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.server.controllers.RelayController;
import com.openrac.server.game.party.MarkerRequest;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;

/**
 * Reads a request to place or remove a map marker for the sender's team.
 */

public class IncomingPingPacket extends IncomingPacket {
    /**
     * Creates the packet, limited by its own bucket.
     */

    public IncomingPingPacket() {
        super(true, Connection::getPingLimit);
    }

    /**
     * Hands the marker to the sender's party.
     * @param connection The connection that sent the request.
     * @param payload The request.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        RelayController.placeMarker(connection.getSession(), MarkerRequest.read(payload), System.nanoTime());
    }
}
