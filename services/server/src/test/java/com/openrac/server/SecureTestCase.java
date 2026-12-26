package com.openrac.server;

import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.channel.socket.DatagramPacket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.utils.auth.ServerKeys;
import com.openrac.common.utils.auth.TestKeys;
import com.openrac.server.controllers.DatagramController;
import com.openrac.server.controllers.SessionController;
import com.openrac.server.game.chat.PlayerCard;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.rac3.RoomSettings;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.Connection;
import com.openrac.server.net.datagrams.SecureLink;
import com.openrac.server.net.packets.PacketRouter;

import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.stream.IntStream;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Plays clients with voice and movement over encrypted datagrams, with a codec of their own and
 * without a listening socket.
 */

public abstract class SecureTestCase {
    protected final EmbeddedChannel udp = new EmbeddedChannel();
    private final List<SecurePeer> peers = new ArrayList<>();
    protected long now = 1_000_000_000L;
    protected long sealed; // The last secure sequence used, shared by every peer.

    /**
     * Installs the test server keys.
     * @throws Exception When the keys cannot be created.
     */

    @BeforeEach
    void setup() throws Exception {
        ServerKeys.install(TestKeys.create());
    }

    /**
     * Removes the peers and the keys again.
     */

    @AfterEach
    void finish() {
        ServerKeys.install(null);
        for (SecurePeer peer : peers) {
            SessionController.remove(peer.session);
            peer.tcp.finishAndReleaseAll();
        }
        udp.finishAndReleaseAll();
    }

    /**
     * Seats a host and members in a started match and reads the movement generation.
     * @param host The party's host.
     * @param members The other members.
     * @return The generation the host is told.
     */

    protected int start(SecurePeer host, SecurePeer... members) {
        // The game's own rooms end at eight.
        boolean wide = members.length >= 8;
        Party party = new Party("ABC", host.session, "", "rac3-60-1", wide ? 24 : 8);
        host.session.setParty(party);
        for (SecurePeer member : members) {
            member.session.setParty(party);
            party.add(member.session);
            party.admit(member.session);
        }

        // Everybody has the seat of its own client number.
        int[] clients = IntStream.rangeClosed(0, members.length).toArray();

        // A larger room's settings come in two halves.
        if (wide) RoomSettings.send(party, host.session, RoomSettings.createWide(0, clients));

        RoomSettings.send(party, host.session, RoomSettings.create(0, 41, 0, clients));

        for (SecurePeer member : members) {
            // Only chat clients get the roster and voice packets.
            if (member.session.canChat()) {
                member.packet(Packets.ROSTER);
                member.packet(Packets.VOICE_ROSTER);
            }
            member.packet(Packets.RELAY);
            // Each half is a packet of its own.
            if (wide) member.packet(Packets.RELAY);
        }
        party.setState(MatchState.STARTED, false);

        int generation = ByteBuffer.wrap(host.packet(Packets.STATE_GENERATION)).getInt();
        Assertions.assertNotEquals(0, generation);
        for (SecurePeer member : members) {
            // Only chat clients hear of the audience.
            if (member.session.canChat()) member.packet(Packets.VOICE_ROSTER);

            SecureLink link = member.session.getDatagrams().getSecure();

            // Only state-capable peers are told the generation.
            if (link == null || !link.hasState()) Assertions.assertNull(member.tcp.readOutbound());
            else Assertions.assertEquals(generation, ByteBuffer.wrap(member.packet(Packets.STATE_GENERATION)).getInt());
        }
        return generation;
    }

    /**
     * Proves a peer's downlink on the clock TCP arrivals use.
     * @param peer The peer.
     * @throws Exception When the exchange fails.
     */

    protected void openPath(SecurePeer peer) throws Exception {
        now = System.nanoTime() - 1_000_000_000L;
        peer.bind(1);

        int echo = peer.probe((int) ++sealed, 0);

        now += 900_000_000L;
        peer.probe((int) ++sealed, echo);
    }

    /**
     * Builds a movement envelope.
     * @param generation The movement generation.
     * @param sequence The movement sequence.
     * @param peer The session id in the envelope.
     * @return The envelope bytes.
     */

    protected static byte[] createMovement(int generation, int sequence, int peer) {
        return ByteBuffer.allocate(48).putInt(generation).putInt(sequence).putInt(peer)
                .put((byte) 10).put((byte) 0x80).put((byte) 2).put((byte) 9).array();
    }

    /**
     * Independent peer codec using the keys returned on its embedded login.
     */

    protected final class SecurePeer {
        public final EmbeddedChannel tcp = new EmbeddedChannel();
        public final Session session;
        public final byte[] tx = new byte[32];
        public final byte[] rx = new byte[32];
        public final int id;
        public InetSocketAddress address = new InetSocketAddress("127.0.0.1", 5000 + peers.size());
        public int generation;

        /**
         * Creates a peer with voice and relay state.
         */

        public SecurePeer() {
            this(3);
        }

        /**
         * Creates a peer and, when it has extensions, logs it in and reads its keys.
         * @param extensions The negotiated extension bits.
         */

        public SecurePeer(int extensions) {
            this(extensions, channel -> new Session(channel, "test", false, true, true));
        }

        /**
         * Creates a peer whose session the test makes itself.
         * @param extensions The negotiated extension bits.
         * @param sessions Creates the session on the peer's connection.
         */

        public SecurePeer(int extensions, Function<Channel, Session> sessions) {
            session = sessions.apply(tcp);
            id = session.getId();
            peers.add(this);
            SessionController.add(session);

            // Only a client with the chat bit can use voice.
            if ((extensions & 2) != 0) session.getClient().enableChat(true);
            session.getClient().setExtensions(extensions);

            // A client without extensions never gets secure UDP.
            if (extensions == 0) return;
            SecureLink.offer(session);
            Assertions.assertNull(tcp.readOutbound());
            session.identify("test", "", "a".repeat(64), 0);

            // A voice member needs a player card.
            if (session.canChat()) session.setCard(new PlayerCard(1, "", 0, "1", "abc", false, "none", false));
            keys();
        }

        /**
         * Reads the secure UDP setup and keeps both keys.
         */

        public void keys() {
            SecureLink.offer(session);
            OutgoingPacket setup = tcp.readOutbound();
            ByteBuffer packet = ByteBuffer.wrap(setup.toByteArray());
            Assertions.assertEquals(20, packet.get());
            Assertions.assertEquals(1, packet.get());
            Assertions.assertEquals(session.getClient().getExtensions() & (7 | CapabilityConstants.EXT_STATE_REPEAT | CapabilityConstants.EXT_STATE_COMPACT | CapabilityConstants.EXT_CAMPAIGN), packet.getInt());
            Assertions.assertEquals(id, packet.getInt());
            packet.getInt();
            generation = packet.getInt();
            packet.get(tx).get(rx);
            Assertions.assertFalse(Arrays.equals(tx, rx));
            Assertions.assertFalse(packet.hasRemaining());
        }

        /**
         * Puts the peer in a party and reads the audience revision it is sent.
         * @param party The party to join.
         * @return The published audience revision.
         */

        public int revision(Party party) {
            session.setParty(party);
            party.publishRoster();
            OutgoingPacket roster = tcp.readOutbound();
            Assertions.assertEquals(Packets.ROSTER.ordinal(), roster.toByteArray()[0]);
            OutgoingPacket audience = tcp.readOutbound();
            return ByteBuffer.wrap(audience.toByteArray()).getInt(1);
        }

        /**
         * Encrypts a datagram as the client would.
         * @param kind The datagram kind.
         * @param sequence The sequence number.
         * @param body The plain payload.
         * @return The wire bytes.
         * @throws Exception When encryption fails.
         */

        public byte[] seal(int kind, long sequence, byte[] body) throws Exception {
            byte[] wire = ByteBuffer.allocate(38 + body.length).putInt(0xd5524143).put((byte) 1).put((byte) kind)
                    .putInt(id).putInt(generation).putLong(sequence).array();
            Cipher cipher = Cipher.getInstance("ChaCha20-Poly1305");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(tx, "ChaCha20"),
                    new IvParameterSpec(ByteBuffer.allocate(12).putInt(kind).putLong(sequence).array()));
            cipher.updateAAD(wire, 0, 22);
            cipher.doFinal(body, 0, body.length, wire, 22);
            return wire;
        }

        /**
         * Reads and decrypts the next datagram the server sent this peer.
         * @param kind The datagram kind it must have.
         * @return The decrypted payload.
         * @throws Exception When decryption fails.
         */

        public byte[] read(int kind) throws Exception {
            DatagramPacket packet = udp.readOutbound();
            Assertions.assertNotNull(packet);
            Assertions.assertEquals(address, packet.recipient());
            byte[] wire = new byte[packet.content().readableBytes()];
            packet.content().readBytes(wire);
            Assertions.assertTrue(packet.release());
            Assertions.assertEquals(0, packet.refCnt());
            Assertions.assertEquals(kind, wire[5]);
            Assertions.assertEquals(id, ByteBuffer.wrap(wire).getInt(6));
            Cipher cipher = Cipher.getInstance("ChaCha20-Poly1305");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(rx, "ChaCha20"),
                    new IvParameterSpec(ByteBuffer.allocate(12).putInt(kind).put(wire, 14, 8).array()));
            cipher.updateAAD(wire, 0, 22);
            return cipher.doFinal(wire, 22, wire.length - 22);
        }

        /**
         * Delivers a datagram to the server from this peer's address.
         * @param wire The wire bytes.
         */

        public void send(byte[] wire) {
            DatagramController.receiveSecure(udp, address, Unpooled.wrappedBuffer(wire), now);
        }

        /**
         * Binds the peer and checks the echoed sequence.
         * @param seq The bind sequence.
         * @throws Exception When the exchange fails.
         */

        public void bind(long seq) throws Exception {
            send(seal(0, seq, new byte[]{(byte) (session.canChat() ? 1 : 0)}));
            Assertions.assertEquals(seq, ByteBuffer.wrap(read(0)).getLong());
        }

        /**
         * Answers a state probe and checks its serial.
         * @param serial The probe serial.
         * @param echo The challenge echoed back.
         * @return The server's next challenge.
         * @throws Exception When the exchange fails.
         */

        public int probe(int serial, int echo) throws Exception {
            send(seal(2, serial, ByteBuffer.allocate(8).putInt(serial).putInt(echo).array()));
            ByteBuffer reply = ByteBuffer.wrap(read(2));
            Assertions.assertEquals(serial, reply.getInt());
            return reply.getInt();
        }

        /**
         * Sends a state envelope over TCP, as a client does when UDP is blocked.
         * @param body The envelope.
         */

        public void fallback(byte[] body) {
            // An empty embedded pipeline has no context to wrap.
            if (tcp.pipeline().first() == null) tcp.pipeline().addLast(new ChannelInboundHandlerAdapter());
            Connection connection = new Connection(tcp.pipeline().firstContext());
            connection.setSession(session);
            PacketRouter.getGame(Packets.RELAY_STATE).handle(connection, new InputBuffer(body));
        }

        /**
         * Reads the next TCP packet and checks its id.
         * @param kind The packet it must be.
         * @return The packet body after its id.
         */

        public byte[] packet(Packets kind) {
            OutgoingPacket packet = tcp.readOutbound();
            Assertions.assertNotNull(packet);
            byte[] bytes = packet.toByteArray();
            Assertions.assertEquals(kind.ordinal(), bytes[0]);
            return Arrays.copyOfRange(bytes, 1, bytes.length);
        }
    }
}
