package com.openrac.server.net.packets.game.in;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.openrac.common.net.EmbeddedPeer;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.out.HelloPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.hub.net.netty.HubChannelInitializer;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.net.discovery.ServerListing;
import com.openrac.server.net.netty.GameChannelInitializer;

/**
 * What a client is offered after its HELLO, on a server and on a hub.
 */

@DisplayName("Hello packet")
class IncomingHelloPacketTests {
    @ParameterizedTest
    @CsvSource({"126, true, true", "62, true, false", "94, false, true", "30, false, false", "0, false, false"})
    @DisplayName("A game offer appends only the requested fields in wire order")
    void testGameOffer(int flags, boolean policy, boolean chat) {
        EmbeddedPeer peer = new EmbeddedPeer(new GameChannelInitializer());
        try {
            // Flag zero is a plain HELLO without extras.
            peer.send(flags == 0 ? new HelloPacket("1", "Player") : hello(flags));
            int id = peer.receive(Packets.HELLO).readInt();
            InputBuffer offer = peer.receive(Packets.UDP);

            offer.readLong();
            offer.readInt();
            offer.readUnsignedByte();
            offer.readLong();
            // The policy hash is offered only when requested.
            if (policy) Assertions.assertEquals(ServerListing.getPolicy().getHash(), offer.readString());
            // The chat byte follows the policy hash.
            if (chat) Assertions.assertEquals(1, offer.readUnsignedByte());
            Assertions.assertEquals(0, offer.size());
            Assertions.assertEquals(chat, SessionController.get(id).canChat());
            peer.assertSilent();
        } finally {
            peer.channel.finishAndReleaseAll();
        }
    }

    @Test
    @DisplayName("A hub offer ends at the resume token whatever extensions are requested")
    void testHubOffer() {
        EmbeddedPeer peer = new EmbeddedPeer(new HubChannelInitializer());
        try {
            peer.send(hello(126));
            peer.receive(Packets.HELLO);
            InputBuffer offer = peer.receive(Packets.UDP);
            Assertions.assertEquals(0, offer.readLong());
            Assertions.assertEquals(0, offer.readInt());
            Assertions.assertNotEquals(0, offer.readUnsignedByte() & CapabilityConstants.FEATURE_SERVERS);
            Assertions.assertEquals(0, offer.readLong());
            Assertions.assertEquals(0, offer.size());
        } finally {
            peer.channel.finishAndReleaseAll();
        }
    }

    /**
     * Builds a game HELLO carrying a mod declaration.
     * @param flags Capability bits.
     * @return The packet.
     */

    private static HelloPacket hello(int flags) {
        HelloPacket packet = new HelloPacket("rac3-online-1", "Player", flags, 1, "12345678", DiscRegion.PAL, 16);
        packet.writeString("none");
        return packet;
    }
}
