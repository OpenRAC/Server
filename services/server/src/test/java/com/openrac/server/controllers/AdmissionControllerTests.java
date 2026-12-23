package com.openrac.server.controllers;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.system.constants.RoomConstants;
import com.openrac.common.utils.Clock;
import com.openrac.server.SessionTestCase;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.PartyConstants;

import java.net.InetSocketAddress;
import java.net.SocketAddress;

/**
 * Checks how fast a player may ask for seats, how many games it may open, and the channel password.
 */

@DisplayName("Admission Controller Tests")
class AdmissionControllerTests extends SessionTestCase {
    @Test
    @DisplayName("Creator quotas and join cooldowns follow keys across connections")
    void testCreatorQuota() {
        Session first = open(), second = open();
        String root = "cf".repeat(32);
        first.identify("Host", root, "", 0);
        second.identify("Host", root, "", 0);
        PartyController.create(first, "", FAMILY, 1, 4);
        PartyController.create(second, "", FAMILY, 1, 4);
        Assertions.assertNotNull(first.getParty());
        Assertions.assertNull(second.getParty());
        long now = Clock.now();
        Assertions.assertTrue(AdmissionController.begin(first, now));
        Assertions.assertFalse(AdmissionController.begin(second, now + 749));
        Assertions.assertTrue(AdmissionController.begin(second, now + 750));
    }

    @Test
    @DisplayName("A creator who left a game that goes on can open another")
    void testCreatorLeaves() {
        Session host = open(), peer = open();
        host.identify("Host", "ce".repeat(32), "", 0);
        PartyController.create(host, "", FAMILY, 1, 4);
        Party first = host.getParty();
        MembershipController.join(peer, first.getCode(), FAMILY, 1);
        Assertions.assertSame(first, peer.getParty());
        MembershipController.leave(host);
        Assertions.assertSame(first, peer.getParty());
        PartyController.create(host, "", FAMILY, 1, 4);
        Assertions.assertNotNull(host.getParty());
        Assertions.assertNotSame(first, host.getParty());
    }

    @Test
    @DisplayName("Open games on a shared address have their own quota")
    void testAddressQuota() {
        for (int index = 0; index <= PartyConstants.MAX_GAMES_PER_IP; index++) {
            EmbeddedChannel channel = new EmbeddedChannel() {
                /**
                 * @return A shared address for every host.
                 */

                @Override
                protected SocketAddress remoteAddress0() {
                    return new InetSocketAddress("192.0.2.5", 3550);
                }
            };
            Session host = new Session(channel, "Guest", false, false, false);
            track(host);
            PartyController.create(host, "", FAMILY, 1, 4);
            Assertions.assertEquals(index < PartyConstants.MAX_GAMES_PER_IP, host.getParty() != null);
        }
    }

    @Test
    @DisplayName("A password sent in the clear unlocks nothing")
    void testPlaintextPassword() {
        Session plain = open();
        PartyPacket request = new PartyPacket(Opcodes.Party.CHANNEL2);

        request.writeUnsignedByte(RoomConstants.POLICY_VERSION);
        request.writeString("password");
        send(plain, request);

        InputBuffer response = read(plain);

        Assertions.assertEquals(Opcodes.Party.CHANNEL2.ordinal(), response.readUnsignedByte());
        Assertions.assertEquals(Opcodes.Error.SECURE_ONLY.ordinal() + 1, response.readUnsignedByte());
        Assertions.assertFalse(plain.getAccess().isUnlocked());
    }
}
