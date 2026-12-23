package com.openrac.server.game.party;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.TimePacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.SessionTestCase;
import com.openrac.server.controllers.MembershipController;
import com.openrac.server.controllers.PartyController;
import com.openrac.server.game.session.Session;

/**
 * Checks the round trips a TIME reply ends with, against a party and a player outside it.
 */

@DisplayName("Score Pings Tests")
class ScorePingsTests extends SessionTestCase {
    /**
     * @return A new session whose client reads its party's round trips.
     */

    private Session connect() {
        Session session = open();

        session.getClient().setExtensions(CapabilityConstants.EXT_FILTERS | CapabilityConstants.EXT_SCORE_PING);

        return session;
    }

    /**
     * Answers a clock request and checks its fixed part.
     * @param session The session asking.
     * @param now When it asks.
     * @return What follows the fixed part.
     */

    private static InputBuffer answer(Session session, long now) {
        TimePacket packet = new TimePacket(1, now);

        packet.writeLong(42);
        ScorePings.append(session, packet, now);

        InputBuffer data = new InputBuffer(packet.toByteArray());

        data.readUnsignedByte();
        Assertions.assertEquals(1, data.readLong());
        Assertions.assertEquals(now, data.readLong());
        Assertions.assertEquals(42, data.readLong());

        return data;
    }

    @Test
    @DisplayName("Samples go to members whose client reads them, and expire")
    void testSamples() {
        Session host = connect();
        Session guest = connect();
        Session other = connect();

        PartyController.create(host, "", FAMILY, 1, 4);
        MembershipController.join(guest, host.getParty().getCode(), FAMILY, 1);
        guest.getClient().setExtensions(CapabilityConstants.EXT_FILTERS);
        host.getLatency().echo(host.getLatency().challenge(100), 151);
        Assertions.assertEquals(0, answer(guest, 200).size());
        Assertions.assertEquals(0, answer(other, 200).size());

        InputBuffer data = answer(host, 200);

        Assertions.assertEquals(2, data.readUnsignedByte());
        Assertions.assertEquals(host.getId(), data.readInt());
        Assertions.assertEquals(51, data.readUnsignedShort());
        Assertions.assertEquals(guest.getId(), data.readInt());
        Assertions.assertEquals(65535, data.readUnsignedShort());
        Assertions.assertEquals(0, data.size());

        // The host's own sample is too old by now.
        data = answer(host, 15152);
        data.readUnsignedByte();
        data.readInt();
        Assertions.assertEquals(65535, data.readUnsignedShort());

        // Round trips need the party policies' extension as well.
        guest.getClient().setExtensions(CapabilityConstants.EXT_SCORE_PING);
        Assertions.assertEquals(0, answer(guest, 200).size());
    }
}
