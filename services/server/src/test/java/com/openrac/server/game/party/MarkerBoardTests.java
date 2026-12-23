package com.openrac.server.game.party;

import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.game.chat.PlayerCard;
import com.openrac.server.game.rac3.RoomSettings;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.packets.PacketRouter;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Checks team markers on the real party: who may place them, who sees them and when they expire.
 */

@DisplayName("Marker Board Tests")
class MarkerBoardTests {
    private static final long SECOND = 1_000_000_000L;
    private final List<Peer> peers = new ArrayList<>();
    private final Peer host = new Peer(), split = new Peer(), foe = new Peer(), legacy = new Peer();
    private final Party party = new Party("ABC", host.session, "", "rac3-60-1", 8);
    private int revision;
    private int generation;

    /**
     * Seats the four peers in one party. The split peer plays two local players and the legacy peer takes no markers.
     */

    MarkerBoardTests() {
        split.session.getClient().setPlayers(2);
        legacy.session.getClient().setExtensions(7);
        for (Peer peer : peers) {
            peer.session.setParty(party);

            // The host already founded the party.
            if (peer != host) {
                party.add(peer.session);
                party.admit(peer.session);
            }
        }
    }

    /**
     * Releases every peer's channel.
     */

    @AfterEach
    void close() {
        for (Peer peer : peers) peer.channel.finishAndReleaseAll();
    }

    /**
     * Sends the host's match settings with the given map, mode and second seat's side.
     * @param level The map number.
     * @param mode The game mode.
     * @param secondSide The team of the split peer's second player.
     */

    private void settings(int level, int mode, int secondSide) {
        byte[] settings = RoomSettings.create(++revision, level, mode, 0, 1, 1, 2, 3);

        RoomSettings.setSide(settings, 2, secondSide);
        RoomSettings.setSide(settings, 3, 1);
        RoomSettings.send(party, host.session, settings);
    }

    /**
     * Starts a match and reads the generation the party announces.
     * @param level The map number.
     * @param mode The game mode.
     */

    private void start(int level, int mode) {
        settings(level, mode, 0);
        party.setState(MatchState.STARTED, false);

        // Individual play has no teams, so it announces no generation.
        generation = mode == 2 ? 0 : announcement(level);
    }

    /**
     * Reads the generation announcement from the capable peers and checks the others got none.
     * @param map The map the announcement names.
     * @return The announced generation.
     */

    private int announcement(int map) {
        ByteBuffer bytes = host.read();
        Assertions.assertNotNull(bytes);
        Assertions.assertEquals(5, bytes.remaining());
        int gen = bytes.getInt();
        Assertions.assertEquals(map, bytes.get());
        Assertions.assertEquals(map == 0, gen == 0);
        Assertions.assertEquals(gen, split.read().getInt());
        Assertions.assertEquals(gen, foe.read().getInt());
        Assertions.assertNull(legacy.read());
        return gen;
    }

    /**
     * Builds a marker request for the current generation.
     * @param id The marker id.
     * @param flags The kind, cancel and local player bits.
     * @return The request envelope.
     */

    private InputBuffer request(int id, int flags) {
        return new InputBuffer(ByteBuffer.allocate(12).putInt(generation).put((byte) id).put((byte) flags)
                .putShort((short) (id * 64)).putShort((short) 32768).putShort((short) 0).array());
    }

    /**
     * One test client: a channel and a chat-capable session that reads back marker packets.
     */

    private final class Peer {
        final EmbeddedChannel channel = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
        final Session session = new Session(channel, "test", false, true, true);

        /**
         * Creates the peer and registers it with the test.
         */

        Peer() {
            peers.add(this);
            session.getClient().enableChat(false);
            session.getClient().setExtensions(CapabilityConstants.EXT_PING);
            session.setCard(new PlayerCard(1, "", 0, "1", "abc", false, "none", false));
        }

        /**
         * Skips other packets to the next ping packet.
         * @return The ping body, or null when none was sent.
         */

        ByteBuffer read() {
            OutgoingPacket packet;
            // The queue ends with null.
            while ((packet = channel.readOutbound()) != null) {
                ByteBuffer bytes = ByteBuffer.wrap(packet.toByteArray());

                // Only ping packets matter to these tests.
                if (bytes.get() == Packets.PING.ordinal()) return bytes.slice();
            }
            return null;
        }

        /**
         * Reads one marker and checks every field.
         * @param source The peer that placed it.
         * @param id The marker id.
         * @param flags The expected kind, cancel and local player bits.
         */

        void expect(Peer source, int id, int flags) {
            ByteBuffer packet = read();
            Assertions.assertNotNull(packet);
            Assertions.assertEquals(source.session.getId(), packet.getInt());
            Assertions.assertEquals(generation, packet.getInt());
            Assertions.assertEquals(id, packet.get() & 255);
            Assertions.assertEquals(flags, packet.get() & 255);
            Assertions.assertEquals(id * 64, packet.getShort());
            Assertions.assertEquals(32768, packet.getShort() & 65535);
            Assertions.assertEquals(0, packet.getShort());
            Assertions.assertFalse(packet.hasRemaining());
        }
    }

    @Nested
    @DisplayName("Marker Tests")
    class MarkerTests {
        @Test
        @DisplayName("The packet router stamps the sender and filters each listener")
        void testPacketRouter() {
            start(41, 0);
            Connection connection = new Connection(split.channel.pipeline().firstContext());
            connection.setSession(split.session);
            PacketRouter.getGame(Packets.PING).handle(connection, request(1, 11));
            split.expect(split, 1, 11);
            host.expect(split, 1, 11);
            Assertions.assertNull(foe.read());
            Assertions.assertNull(legacy.read());
        }

        @Test
        @DisplayName("Split players have independent limits and cannot cancel each other")
        void testSplitPlayers() {
            start(41, 1);
            party.getRelay().placeMarker(split.session, MarkerRequest.read(request(1, 0)), 0);
            party.getRelay().placeMarker(split.session, MarkerRequest.read(request(1, 12)), 0);
            party.getRelay().placeMarker(split.session, MarkerRequest.read(request(1, 8)), 0);
            party.getRelay().placeMarker(split.session, MarkerRequest.read(request(1, 4)), 0);
            party.getRelay().placeMarker(split.session, MarkerRequest.read(request(2, 0)), SECOND - 1);
            party.getRelay().placeMarker(split.session, MarkerRequest.read(request(2, 0)), SECOND);
            host.expect(split, 1, 0);
            host.expect(split, 1, 8);
            host.expect(split, 1, 4);
            host.expect(split, 2, 0);
            Assertions.assertNull(host.read());
        }

        @Test
        @DisplayName("Markers expire, and a tap on the same spot cancels it")
        void testExpiry() {
            start(41, 0);
            for (int i = 1; i <= 3; i++) {
                party.getRelay().placeMarker(host.session, MarkerRequest.read(request(i, i)), (i - 1) * SECOND);
                split.expect(host, i, i);
            }
            party.getRelay().placeMarker(host.session, MarkerRequest.read(request(4, 0)), 6 * SECOND - 1);
            Assertions.assertNull(split.read());
            party.getRelay().placeMarker(host.session, MarkerRequest.read(request(4, 0)), 6 * SECOND);
            split.expect(host, 4, 0);
            InputBuffer again = request(5, 2);
            again.buffer().putShort(6, (short) (4 * 64 + 32));
            party.getRelay().placeMarker(host.session, MarkerRequest.read(again), 6 * SECOND);
            split.expect(host, 4, 4);
        }

        @Test
        @DisplayName("A team switch or map change retires markers, and individual play has none")
        void testGenerations() {
            start(41, 0);
            int old = generation;
            settings(41, 0, 1);
            int mixed = announcement(41);
            Assertions.assertNotEquals(old, mixed);
            party.getRelay().placeMarker(host.session, MarkerRequest.read(request(1, 1)), 0);
            Assertions.assertNull(host.read());
            generation = mixed;
            party.getRelay().placeMarker(split.session, MarkerRequest.read(request(1, 0)), 0);
            party.getRelay().placeMarker(host.session, MarkerRequest.read(request(2, 0)), 0);
            host.expect(host, 2, 0);
            Assertions.assertNull(split.read());
            party.setState(MatchState.STAGING, false);
            announcement(0);
            start(43, 2);
            party.getRelay().placeMarker(host.session, MarkerRequest.read(request(1, 0)), SECOND);
            Assertions.assertNull(host.read());
            Assertions.assertNull(split.read());
            party.setState(MatchState.STAGING, false);
            start(44, 1);
            Assertions.assertNotEquals(mixed, generation);
        }

        @Test
        @DisplayName("An invalid envelope or wrong local player never reaches anyone")
        void testInvalid() {
            start(41, 0);
            for (int size : new int[]{0, 11, 13, 16}) party.getRelay().placeMarker(host.session, MarkerRequest.read(new InputBuffer(new byte[size])), 0);
            party.getRelay().placeMarker(legacy.session, MarkerRequest.read(request(1, 0)), 0);
            party.getRelay().placeMarker(host.session, MarkerRequest.read(request(1, 8)), 0);
            party.getRelay().placeMarker(host.session, MarkerRequest.read(request(0, 1)), 0);
            InputBuffer extreme = request(1, 0);
            extreme.buffer().putShort(10, (short) -1);
            party.getRelay().placeMarker(host.session, MarkerRequest.read(extreme), 0);
            for (Peer peer : peers) Assertions.assertNull(peer.read());
        }
    }
}
