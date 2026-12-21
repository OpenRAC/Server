package com.openrac.server.party;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.MatchState;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.server.Session;
import com.openrac.server.chat.PlayerCard;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.PacketRouter;
import com.openrac.server.relay.RelayFrame;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PingRouterTests {
    private static final long SECOND = 1_000_000_000L;
    private final List<Peer> peers = new ArrayList<>();
    private final Peer host = new Peer(), split = new Peer(), foe = new Peer(), legacy = new Peer();
    private final Party party = new Party("ABC", host.session, "", "rac3-60-1", 8);
    private int revision;
    private int generation;

    private final class Peer {
        final EmbeddedChannel channel = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
        final Session session = new Session(channel, "test", false, true, true);

        Peer() {
            peers.add(this);
            session.enableChat(false);
            session.setExtensions(NetworkConstants.EXT_PING);
            session.setCard(new PlayerCard(1, "", 0, "1", "abc", false, "none", false));
        }

        ByteBuffer read() {
            OutgoingPacket packet;
            while ((packet = channel.readOutbound()) != null) {
                ByteBuffer bytes = ByteBuffer.wrap(packet.toByteArray());
                if (bytes.get() == 24) return bytes.slice();
            }
            return null;
        }

        void expect(Peer source, int id, int flags) {
            ByteBuffer packet = read();
            assertNotNull(packet);
            assertEquals(source.session.getId(), packet.getInt());
            assertEquals(generation, packet.getInt());
            assertEquals(id, packet.get() & 255);
            assertEquals(flags, packet.get() & 255);
            assertEquals(id * 64, packet.getShort());
            assertEquals(32768, packet.getShort() & 65535);
            assertEquals(0, packet.getShort());
            assertFalse(packet.hasRemaining());
        }
    }

    PingRouterTests() {
        split.session.setPlayers(2);
        legacy.session.setExtensions(7);
        for (Peer peer : peers) {
            peer.session.setParty(party);
            if (peer != host) {
                party.add(peer.session);
                party.admit(peer.session);
            }
        }
    }

    @AfterEach
    void close() {
        for (Peer peer : peers) peer.channel.finishAndReleaseAll();
    }

    private void settings(int level, int mode, int secondSide) {
        ByteBuffer b = ByteBuffer.allocate(441);
        b.put((byte) 2).putInt(1).putInt(1).putInt(-1).putInt(0).putInt(437, ++revision);
        b.order(ByteOrder.LITTLE_ENDIAN).putShort(397, (short) level).putInt(401, mode);
        int slot = 0;
        for (int client : new int[]{0, 1, 1, 2, 3, -1, -1, -1}) b.putShort(241 + 2 * slot++, (short) client);
        b.putShort(229, (short) secondSide).putShort(231, (short) 1);
        assertTrue(party.relay(host.session, 0, new RelayFrame(host.session, b.array()), b.array()));
    }

    private void start(int level, int mode) {
        settings(level, mode, 0);
        party.setState(MatchState.STARTED, false);
        generation = mode == 2 ? 0 : announcement(level);
    }

    private int announcement(int map) {
        ByteBuffer bytes = host.read();
        assertNotNull(bytes);
        assertEquals(5, bytes.remaining());
        int gen = bytes.getInt();
        assertEquals(map, bytes.get());
        assertEquals(map == 0, gen == 0);
        assertEquals(gen, split.read().getInt());
        assertEquals(gen, foe.read().getInt());
        assertNull(legacy.read());
        return gen;
    }

    private InputBuffer request(int id, int flags) {
        return new InputBuffer(ByteBuffer.allocate(12).putInt(generation).put((byte) id).put((byte) flags)
                .putShort((short) (id * 64)).putShort((short) 32768).putShort((short) 0).array());
    }

    @Test
    void packetRouterStampsSenderAndFiltersEachListener() {
        start(41, 0);
        Connection connection = new Connection(split.channel.pipeline().firstContext());
        connection.setSession(split.session);
        PacketRouter.getGame(Packets.PING).handle(connection, request(1, 11));
        split.expect(split, 1, 11);
        host.expect(split, 1, 11);
        assertNull(foe.read());
        assertNull(legacy.read());
    }

    @Test
    void splitPlayersHaveIndependentLimitsAndCannotCancelEachOther() {
        start(41, 1);
        party.ping(split.session, request(1, 0), 0);
        party.ping(split.session, request(1, 12), 0);
        party.ping(split.session, request(1, 8), 0);
        party.ping(split.session, request(1, 4), 0);
        party.ping(split.session, request(2, 0), SECOND - 1);
        party.ping(split.session, request(2, 0), SECOND);
        host.expect(split, 1, 0);
        host.expect(split, 1, 8);
        host.expect(split, 1, 4);
        host.expect(split, 2, 0);
        assertNull(host.read());
    }

    @Test
    void expiryAndSameSpotBeforeEcho() {
        start(41, 0);
        for (int i = 1; i <= 3; i++) {
            party.ping(host.session, request(i, i), (i - 1) * SECOND);
            split.expect(host, i, i);
        }
        party.ping(host.session, request(4, 0), 6 * SECOND - 1);
        assertNull(split.read());
        party.ping(host.session, request(4, 0), 6 * SECOND);
        split.expect(host, 4, 0);
        InputBuffer again = request(5, 2);
        again.buffer().putShort(6, (short) (4 * 64 + 32));
        party.ping(host.session, again, 6 * SECOND);
        split.expect(host, 4, 4);
    }

    @Test
    void teamSwitchMapChangeAndIndividualPlay() {
        start(41, 0);
        int old = generation;
        settings(41, 0, 1);
        int mixed = announcement(41);
        assertNotEquals(old, mixed);
        party.ping(host.session, request(1, 1), 0);
        assertNull(host.read());
        generation = mixed;
        party.ping(split.session, request(1, 0), 0);
        party.ping(host.session, request(2, 0), 0);
        host.expect(host, 2, 0);
        assertNull(split.read());
        party.setState(MatchState.STAGING, false);
        announcement(0);
        start(43, 2);
        party.ping(host.session, request(1, 0), SECOND);
        assertNull(host.read());
        assertNull(split.read());
        party.setState(MatchState.STAGING, false);
        start(44, 1);
        assertNotEquals(mixed, generation);
    }

    @Test
    void invalidEnvelopeAndWrongLocalNeverReachAPlayer() {
        start(41, 0);
        for (int size : new int[]{0, 11, 13, 16}) party.ping(host.session, new InputBuffer(new byte[size]), 0);
        party.ping(legacy.session, request(1, 0), 0);
        party.ping(host.session, request(1, 8), 0);
        party.ping(host.session, request(0, 1), 0);
        InputBuffer extreme = request(1, 0);
        extreme.buffer().putShort(10, (short) -1);
        party.ping(host.session, extreme, 0);
        for (Peer peer : peers) assertNull(peer.read());
    }
}
