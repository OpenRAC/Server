package com.openrac.server.net.packets.game.in;

import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.out.TimePacket;
import com.openrac.server.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.party.ScorePings;
import com.openrac.utils.Clock;

/**
 * Answers a clock request with the client's own time and the server's.
 */

public class IncomingTimePacket extends IncomingPacket {
    /**
     * Creates the packet, limited like clock requests.
     */

    public IncomingTimePacket() {
        super(true, Connection::getTimeLimit);
    }

    /**
     * Sends the two times back.
     * @param connection The connection that asked.
     * @param payload The time packet's payload.
     */

    @Override
    public void handle(Connection connection, InputBuffer payload) {
        Session session = connection.getSession();
        long mark = payload.readLong();
        long now = Clock.now();
        if (session.filters() && mark == -1 && payload.size() == Long.BYTES) {
            session.latency.echo(payload.readLong(), now);
            return;
        }
        TimePacket reply = new TimePacket(mark, now);
        if (session.filters()) reply.writeLong(session.latency.challenge(now));
        ScorePings.append(session, reply, now);
        session.send(reply);
    }
}
