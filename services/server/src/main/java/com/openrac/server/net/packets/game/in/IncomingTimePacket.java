package com.openrac.server.net.packets.game.in;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.common.utils.Clock;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;

/**
 * Reads a clock request, or the answer to the challenge the last one came back with.
 */

public class IncomingTimePacket extends IncomingPacket {
    /**
     * Creates the packet, limited like clock requests.
     */

    public IncomingTimePacket() {
        super(true, Connection::getTimeLimit);
    }

    /**
     * Answers the request, or takes the round trip its challenge measured.
     * @param connection The connection that asked.
     * @param payload The time packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Session session = connection.getSession();
        long mark = payload.readLong();
        long now = Clock.now();

        // Only newer clients return the challenge.
        if (session.hasFilters() && mark == NetworkConstants.LATENCY_ANSWER && payload.size() == Long.BYTES) session.getLatency().echo(payload.readLong(), now);
        else SessionController.answerClock(session, mark, now);
    }
}
