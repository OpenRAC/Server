package com.openrac.server.net.packets.game.in;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.server.controllers.RelayController;
import com.openrac.server.game.relay.StateBundle;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.datagrams.SecureLink;
import com.openrac.server.net.packets.model.IncomingPacket;

/**
 * Reads game data for another member, or for every other. What limits it depends on what it
 * carries, so the relay checks that itself.
 */

public class IncomingRelayPacket extends IncomingPacket {
    private final boolean stamped;

    /**
     * Creates the packet.
     * @param stamped Whether it carries stamped movement instead of events.
     */

    public IncomingRelayPacket(boolean stamped) {
        super(true);
        this.stamped = stamped;
    }

    /**
     * Relays the data to one member or to every other.
     * @param connection The connection that sent the data.
     * @param payload The relay packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Session session = connection.getSession();

        // A superseded connection must not relay for the session.
        if (stamped ? !session.isOn(connection.getChannel()) : !session.getRelay().receive(connection.getChannel())) return;

        // Events and objects only ever come this way.
        if (!stamped) {
            RelayController.relay(connection, session, payload);
            return;
        }

        SecureLink link = session.getDatagrams().getSecure();
        byte[] body = payload.readRemainingBytes();

        // Stamped movement may switch between this connection and datagrams.
        if (link != null && link.hasRepeats() && StateBundle.isBundle(body) && StateBundle.isOfBots(body)) RelayController.relayBots(session, null, body, System.nanoTime());
        else RelayController.relayState(connection, session, link, new InputBuffer(body), System.nanoTime());
    }
}
