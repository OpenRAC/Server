package com.openrac.server.net.packets.game.in;

import com.openrac.net.packets.model.InputBuffer;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.party.PartyController;
import com.openrac.utils.Clock;

/**
 * Only a fixed pair of digests can answer the game server's outstanding challenge.
 */

public class IncomingIntegrityPacket extends IncomingPacket {
    /**
     * Responses share the clock request budget.
     */

    public IncomingIntegrityPacket() {
        super(true, Connection::getTimeLimit);
    }

    /**
     * @param connection The authenticated link answering for itself.
     * @param payload Operation, match, round and two digests.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        if (payload.size() != 41 || payload.readUnsignedByte() != 2) {
            connection.strike("INTEGRITY");
            return;
        }
        PartyController.answer(connection.getSession(), payload.readInt(), payload.readInt(), payload.readRemainingBytes(), Clock.now());
    }
}
