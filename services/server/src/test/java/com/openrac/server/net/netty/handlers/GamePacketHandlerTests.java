package com.openrac.server.net.netty.handlers;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.limits.ConnectionLimit;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.out.ChatPacket;
import com.openrac.common.net.packets.out.DataPacket;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.system.constants.NetworkConstants;
import com.openrac.server.Client;
import com.openrac.server.ClientTestCase;
import com.openrac.server.Listing;
import com.openrac.server.system.constants.ChatConstants;
import com.openrac.server.system.constants.ConnectionConstants;
import com.openrac.server.system.constants.PartyConstants;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.UnknownHostException;

/**
 * Checks what the pipeline does with a connection before any packet runs: framing, unknown packets,
 * rates, strikes and connections per address.
 */

@DisplayName("Game Packet Handler Tests")
class GamePacketHandlerTests extends ClientTestCase {
    @Nested
    @DisplayName("Frame Tests")
    class FrameTests {
        @Test
        @DisplayName("A packet before hello closes the connection")
        void testPacketBeforeHello() {
            Client client = open();
            client.send(new PartyPacket(Opcodes.Party.CREATE));

            Assertions.assertFalse(client.channel.isActive());
        }

        @Test
        @DisplayName("A frame over the limit closes the connection")
        void testOversizedFrame() {
            Client client = connect("Qwark");

            client.send(new DataPacket(NetworkConstants.BROADCAST, new byte[NetworkConstants.MAX_FRAME_LENGTH]));

            Assertions.assertFalse(client.channel.isActive());
        }

        @Test
        @DisplayName("An unknown packet id closes the connection")
        void testUnknownPacket() {
            Client client = connect("Nefarious");

            client.send(new OutgoingPacket(Packets.values().length));

            Assertions.assertFalse(client.channel.isActive());
        }
    }

    @Nested
    @DisplayName("Limit Tests")
    class LimitTests {
        @Test
        @DisplayName("Chat past its rate is dropped, then a flood closes the connection")
        void testChatFlood() {
            Client host = connect("Ratchet");

            host.create();

            // A burst within the limit all goes through.
            for (int i = 0; i < ChatConstants.CHAT_BURST; i++) {
                host.send(new ChatPacket("Hello " + i));
                host.receive(Packets.CHAT);
            }

            // The next message is over the rate: dropped, the link stays open.
            host.send(new ChatPacket("Too fast"));
            host.assertSilent();
            Assertions.assertTrue(host.channel.isActive());

            // A sustained flood runs out the strikes and is closed.
            for (int i = 0; i <= ConnectionConstants.STRIKE_BURST && host.channel.isActive(); i++) host.send(new ChatPacket("Spam"));

            Assertions.assertFalse(host.channel.isActive());
        }

        @Test
        @DisplayName("List requests share the party rate, then are dropped and struck")
        void testListFlood() {
            Client client = connect("Ratchet");

            // A burst within the limit all gets answers.
            for (int i = 0; i < PartyConstants.PARTY_BURST; i++) Listing.request(client);

            // The next request is over the rate: dropped, the link stays open.
            client.send(new PartyPacket(Opcodes.Party.LIST));
            client.assertSilent();
            Assertions.assertTrue(client.channel.isActive());

            // A sustained flood runs out the strikes and is closed.
            for (int i = 0; i <= ConnectionConstants.STRIKE_BURST && client.channel.isActive(); i++) client.send(new PartyPacket(Opcodes.Party.LIST));

            Assertions.assertFalse(client.channel.isActive());
        }

        @Test
        @DisplayName("An address may only hold so many connections")
        void testConnectionsPerAddress() throws UnknownHostException {
            InetAddress address = InetAddress.getByName("192.0.2.7");

            for (int i = 0; i < ConnectionConstants.MAX_CONNECTIONS_PER_ADDRESS; i++)
                Assertions.assertTrue(ConnectionLimit.open(address, ConnectionConstants.MAX_CONNECTIONS_PER_ADDRESS));

            Assertions.assertFalse(ConnectionLimit.open(address, ConnectionConstants.MAX_CONNECTIONS_PER_ADDRESS));

            // A refused connection never owns a slot.
            EmbeddedChannel refused = new EmbeddedChannel(new GamePacketHandler()) {
                /**
                 * @return The counted address for this channel.
                 */

                @Override
                protected SocketAddress remoteAddress0() {
                    return new InetSocketAddress(address, 7770);
                }
            };
            try {
                OutgoingPacket response = refused.readOutbound();
                Assertions.assertArrayEquals(new byte[]{4, 24}, response.toByteArray());
                Assertions.assertFalse(refused.isActive());
                Assertions.assertFalse(ConnectionLimit.open(address, ConnectionConstants.MAX_CONNECTIONS_PER_ADDRESS));
            } finally {
                refused.finishAndReleaseAll();
            }

            // Closing one frees a place for the next.
            ConnectionLimit.close(address);
            Assertions.assertTrue(ConnectionLimit.open(address, ConnectionConstants.MAX_CONNECTIONS_PER_ADDRESS));

            for (int i = 0; i < ConnectionConstants.MAX_CONNECTIONS_PER_ADDRESS; i++) ConnectionLimit.close(address);
        }
    }
}
