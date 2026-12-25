package com.openrac.server.net.packets;

import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.EmbeddedPeer;
import com.openrac.common.net.limits.RateLimit;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.out.ChatPacket;
import com.openrac.server.net.Connection;
import com.openrac.server.net.netty.GameChannelInitializer;
import com.openrac.server.net.packets.model.IncomingPacket;
import com.openrac.server.system.constants.ChatConstants;
import com.openrac.server.system.constants.ConnectionConstants;
import com.openrac.server.system.constants.PartyConstants;
import com.openrac.server.system.constants.RelayConstants;
import com.openrac.server.system.constants.UiConstants;

import java.util.EnumSet;
import java.util.Set;

/**
 * Checks which packets a game server takes, what each requires, and how often a connection may send them.
 */

@DisplayName("Packet Router Tests")
class PacketRouterTests {
    private static final Set<Packets> FROM_PLAYERS = EnumSet.of(Packets.HELLO, Packets.PARTY, Packets.CHAT, Packets.DATA, Packets.RELAY,
            Packets.ACCOUNT, Packets.TIME, Packets.UI, Packets.INTEGRITY, Packets.STATUS, Packets.CHAT2, Packets.CARD, Packets.RELAY_STATE,
            Packets.PING, Packets.RESULTS, Packets.STATS, Packets.ROOMS, Packets.WHISPER, Packets.GAME_ADMIN,
            Packets.INVITE, Packets.REPORT, Packets.MAPS);
    private static final Set<Packets> FROM_HUB = EnumSet.of(Packets.HUB, Packets.ERROR, Packets.ADMIN, Packets.RESULTS);

    @Nested
    @DisplayName("Registration Tests")
    class RegistrationTests {
        @Test
        @DisplayName("Every packet a player may send is registered, and no other")
        void testGame() {
            for (Packets packet : Packets.values()) Assertions.assertEquals(FROM_PLAYERS.contains(packet), PacketRouter.getGame(packet) != null, packet.name());
        }

        @Test
        @DisplayName("Every packet the hub may send is registered, and no other")
        void testHub() {
            for (Packets packet : Packets.values()) Assertions.assertEquals(FROM_HUB.contains(packet), PacketRouter.getHub(packet) != null, packet.name());
        }
    }

    @Nested
    @DisplayName("Strict Tests")
    class StrictTests {
        @Test
        @DisplayName("Only the greeting, discovery and map downloads are taken before login")
        void testStrict() {
            for (Packets packet : FROM_PLAYERS)
                Assertions.assertEquals(packet != Packets.HELLO && packet != Packets.STATUS && packet != Packets.MAPS, PacketRouter.getGame(packet).isStrict(), packet.name());
        }

        @Test
        @DisplayName("A strict packet before hello closes the connection")
        void testRefused() {
            EmbeddedPeer peer = new EmbeddedPeer(new GameChannelInitializer());

            peer.send(new ChatPacket("hi"));

            Assertions.assertFalse(peer.channel.isActive());
        }
    }

    @Nested
    @DisplayName("Rate Limit Tests")
    class RateLimitTests {
        @Test
        @DisplayName("A burst past the bucket is refused")
        void testBurst() {
            Connection connection = newConnection();

            Assertions.assertSame(connection.getChatLimit(), PacketRouter.getGame(Packets.CHAT2).getRateLimit(connection));
            assertBurst(PacketRouter.getGame(Packets.CHAT), connection, ChatConstants.CHAT_BURST);
            assertBurst(PacketRouter.getGame(Packets.CARD), connection, 1);
            assertBurst(PacketRouter.getGame(Packets.PING), connection, 12);
            assertBurst(PacketRouter.getGame(Packets.ROOMS), connection, 32);
            Assertions.assertSame(connection.getChatLimit(), PacketRouter.getGame(Packets.WHISPER).getRateLimit(connection));
            Assertions.assertSame(connection.getPartyLimit(), PacketRouter.getGame(Packets.INVITE).getRateLimit(connection));
            assertBurst(PacketRouter.getGame(Packets.PARTY), connection, PartyConstants.PARTY_BURST);
            assertBurst(PacketRouter.getGame(Packets.DATA), connection, RelayConstants.DATA_BURST);
            assertBurst(PacketRouter.getGame(Packets.TIME), connection, ConnectionConstants.TIME_BURST);
            assertBurst(PacketRouter.getGame(Packets.UI), connection, UiConstants.UI_BURST);
        }

        @Test
        @DisplayName("Relays check their limits themselves, by what they carry")
        void testRelay() {
            Assertions.assertNull(PacketRouter.getGame(Packets.RELAY).getRateLimit(newConnection()));
        }

        @Test
        @DisplayName("The greeting is not limited")
        void testHello() {
            Assertions.assertNull(PacketRouter.getGame(Packets.HELLO).getRateLimit(newConnection()));
        }

        @Test
        @DisplayName("Account tokens share the party bucket")
        void testAccount() {
            Connection connection = newConnection();

            Assertions.assertSame(connection.getPartyLimit(), PacketRouter.getGame(Packets.ACCOUNT).getRateLimit(connection));
        }

        private Connection newConnection() {
            EmbeddedChannel channel = new EmbeddedChannel(new ChannelInboundHandlerAdapter());

            return new Connection(channel.pipeline().firstContext());
        }

        private void assertBurst(IncomingPacket packet, Connection connection, int burst) {
            RateLimit limit = packet.getRateLimit(connection);

            for (int i = 0; i < burst; i++) Assertions.assertTrue(limit.take());

            Assertions.assertFalse(limit.take());
        }
    }
}
