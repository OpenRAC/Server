package com.openrac.server;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.utils.Clock;
import com.openrac.server.controllers.MembershipController;
import com.openrac.server.controllers.ResumeController;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.PacketRouter;

import java.util.ArrayList;
import java.util.List;

/**
 * Plays with sessions that never said hello, for the tests that set their clients up by hand.
 */

public abstract class SessionTestCase {
    protected static final String FAMILY = "rac3-60-1";

    private final List<Session> sessions = new ArrayList<>();

    /**
     * Takes every session out of its party and closes its connection.
     */

    @AfterEach
    void closeSessions() {
        for (Session session : sessions.reversed()) {
            MembershipController.leave(session);
            ResumeController.suspend(session, Clock.now());
            ((EmbeddedChannel) session.getChannel()).finishAndReleaseAll();
        }
    }

    /**
     * @return A new session whose client knows party policies.
     */

    protected Session open() {
        Session session = new Session(new EmbeddedChannel(), "user", true, false, true);

        session.getClient().describe(1, "", DiscRegion.PAL, 8);
        session.getClient().enableChat(false);
        session.getClient().setExtensions(CapabilityConstants.EXT_FILTERS);

        return track(session);
    }

    /**
     * @param session A session the test made itself.
     * @return The same session, closed after the test.
     */

    protected Session track(Session session) {
        sessions.add(session);

        return session;
    }

    /**
     * @param session A session.
     * @return The next packet it was sent, after the id.
     */

    protected static InputBuffer read(Session session) {
        OutgoingPacket packet = ((EmbeddedChannel) session.getChannel()).readOutbound();
        InputBuffer payload = new InputBuffer(packet.toByteArray());

        payload.readUnsignedByte();

        return payload;
    }

    /**
     * Runs a packet as if the session's client had sent it.
     * @param session The session.
     * @param packet The packet.
     */

    protected static void send(Session session, OutgoingPacket packet) {
        Connection connection = new Connection(null);
        InputBuffer payload = new InputBuffer(packet.toByteArray());

        connection.setSession(session);
        PacketRouter.getGame(Packets.getFromByte(payload.readUnsignedByte())).handle(connection, payload);
    }
}
