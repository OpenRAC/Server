package com.openrac.server.party;

import com.openrac.net.packets.model.InputBuffer;
import com.openrac.server.net.Connection;
import com.openrac.server.net.SecureDatagram;
import com.openrac.server.net.packets.PacketRouter;
import com.openrac.server.relay.DropReason;
import io.netty.channel.ChannelInboundHandlerAdapter;

import com.openrac.TestKeys;
import com.openrac.identity.ServerKeys;
import com.openrac.net.packets.MatchState;
import com.openrac.net.packets.Packets;
import com.openrac.server.relay.RelayFrame;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.server.Session;
import com.openrac.server.SessionRegistry;
import com.openrac.server.chat.PlayerCard;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.channel.socket.DatagramPacket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Exercise the TLS setup packet and both secure datagram routes without a listening socket. */
class VoiceRouterTests {
    private final EmbeddedChannel udp = new EmbeddedChannel();
    private final List<Peer> peers = new ArrayList<>();
    private long now = 1_000_000_000L;

    @BeforeEach
    void setup() throws Exception {
        ServerKeys.install(TestKeys.create());
    }

    @AfterEach
    void finish() {
        ServerKeys.install(null);
        for (Peer peer : peers) {
            SessionRegistry.remove(peer.session);
            peer.tcp.finishAndReleaseAll();
        }
        udp.finishAndReleaseAll();
    }

    /** Independent peer codec using the keys returned on its embedded login. */
    private final class Peer {
        final EmbeddedChannel tcp = new EmbeddedChannel();
        final Session session = new Session(tcp, "test", false, true, true);
        final byte[] tx = new byte[32];
        final byte[] rx = new byte[32];
        final int id = session.getId();
        InetSocketAddress address = new InetSocketAddress("127.0.0.1", 5000 + peers.size());
        int generation;

        Peer() {
            this(3);
        }

        Peer(int extensions) {
            peers.add(this);
            SessionRegistry.add(session);
            if ((extensions & 2) != 0) session.enableChat(true);
            session.setExtensions(extensions);
            if (extensions == 0) return;
            SecureDatagram.offer(session);
            Assertions.assertNull(tcp.readOutbound());
            session.identify("test", "", "a".repeat(64), 0);
            if (session.canChat()) session.setCard(new PlayerCard(1, "", 0, "1", "abc", false, "none", false));
            keys();
        }

        void keys() {
            SecureDatagram.offer(session);
            OutgoingPacket setup = tcp.readOutbound();
            ByteBuffer packet = ByteBuffer.wrap(setup.toByteArray());
            Assertions.assertEquals(20, packet.get());
            Assertions.assertEquals(1, packet.get());
            Assertions.assertEquals(session.extensions(), packet.getInt());
            Assertions.assertEquals(id, packet.getInt());
            packet.getInt();
            generation = packet.getInt();
            packet.get(tx).get(rx);
            Assertions.assertFalse(Arrays.equals(tx, rx));
            Assertions.assertFalse(packet.hasRemaining());
        }

        int revision(Party party) {
            session.setParty(party);
            party.publishRoster();
            OutgoingPacket roster = tcp.readOutbound();
            Assertions.assertEquals(Packets.ROSTER.ordinal(), roster.toByteArray()[0]);
            OutgoingPacket audience = tcp.readOutbound();
            return ByteBuffer.wrap(audience.toByteArray()).getInt(1);
        }

        byte[] seal(int kind, long sequence, byte[] body) throws Exception {
            byte[] wire = ByteBuffer.allocate(38 + body.length).putInt(0xd5524143).put((byte) 1).put((byte) kind)
                    .putInt(id).putInt(generation).putLong(sequence).array();
            Cipher cipher = Cipher.getInstance("ChaCha20-Poly1305");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(tx, "ChaCha20"),
                    new IvParameterSpec(ByteBuffer.allocate(12).putInt(kind).putLong(sequence).array()));
            cipher.updateAAD(wire, 0, 22);
            cipher.doFinal(body, 0, body.length, wire, 22);
            return wire;
        }

        byte[] read(int kind) throws Exception {
            DatagramPacket packet = udp.readOutbound();
            Assertions.assertNotNull(packet);
            Assertions.assertEquals(address, packet.recipient());
            byte[] wire = new byte[packet.content().readableBytes()];
            packet.content().readBytes(wire);
            packet.release();
            Assertions.assertEquals(kind, wire[5]);
            Assertions.assertEquals(id, ByteBuffer.wrap(wire).getInt(6));
            Cipher cipher = Cipher.getInstance("ChaCha20-Poly1305");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(rx, "ChaCha20"),
                    new IvParameterSpec(ByteBuffer.allocate(12).putInt(kind).put(wire, 14, 8).array()));
            cipher.updateAAD(wire, 0, 22);
            return cipher.doFinal(wire, 22, wire.length - 22);
        }

        void send(byte[] wire) {
            SecureDatagram.receive(udp, address, wire, now);
        }

        void bind(long seq) throws Exception {
            send(seal(0, seq, new byte[]{(byte) (session.canChat() ? 1 : 0)}));
            Assertions.assertEquals(seq, ByteBuffer.wrap(read(0)).getLong());
        }

        int probe(int serial, int echo) throws Exception {
            send(seal(2, serial, ByteBuffer.allocate(8).putInt(serial).putInt(echo).array()));
            ByteBuffer reply = ByteBuffer.wrap(read(2));
            Assertions.assertEquals(serial, reply.getInt());
            return reply.getInt();
        }

        void fallback(byte[] body) {
            if (tcp.pipeline().first() == null) tcp.pipeline().addLast(new ChannelInboundHandlerAdapter());
            Connection connection = new Connection(tcp.pipeline().firstContext());
            connection.setSession(session);
            PacketRouter.getGame(Packets.RELAY_STATE).handle(connection, new InputBuffer(body));
        }

        byte[] packet(Packets kind) {
            OutgoingPacket packet = tcp.readOutbound();
            Assertions.assertNotNull(packet);
            byte[] bytes = packet.toByteArray();
            Assertions.assertEquals(kind.ordinal(), bytes[0]);
            return Arrays.copyOfRange(bytes, 1, bytes.length);
        }
    }

    private int start(Peer host, Peer... members) {
        Party party = new Party("ABC", host.session, "", "rac3-60-1", 8);
        host.session.setParty(party);
        for (Peer member : members) {
            member.session.setParty(party);
            party.add(member.session);
            party.admit(member.session);
        }

        ByteBuffer settings = ByteBuffer.allocate(441);
        settings.put((byte) 2).putInt(1).putInt(1).putInt(-1).putInt(0);
        settings.order(ByteOrder.LITTLE_ENDIAN).putShort(397, (short) 41);
        for (int i = 0; i < 8; i++) settings.putShort(241 + i * 2, (short) (i > members.length ? -1 : i));
        byte[] data = settings.array();
        Assertions.assertTrue(party.relay(host.session, 0, new RelayFrame(host.session, data), data));
        for (Peer member : members) {
            if (member.session.canChat()) {
                member.packet(Packets.ROSTER);
                member.packet(Packets.VOICE_ROSTER);
            }
            member.packet(Packets.RELAY);
        }
        party.setState(MatchState.STARTED, false);

        int generation = ByteBuffer.wrap(host.packet(Packets.STATE_GENERATION)).getInt();
        Assertions.assertNotEquals(0, generation);
        for (Peer member : members) {
            if (member.session.canChat()) member.packet(Packets.VOICE_ROSTER);
            if (member.session.datagrams() == null || !member.session.datagrams().state()) Assertions.assertNull(member.tcp.readOutbound());
            else Assertions.assertEquals(generation, ByteBuffer.wrap(member.packet(Packets.STATE_GENERATION)).getInt());
        }
        return generation;
    }

    private static byte[] movement(int generation, int sequence, int peer) {
        return ByteBuffer.allocate(48).putInt(generation).putInt(sequence).putInt(peer)
                .put((byte) 10).put((byte) 0x80).put((byte) 2).put((byte) 9).array();
    }

    @Test
    void independentDownlinkAndLegacyBroadcast() throws Exception {
        Peer a = new Peer(5);
        Peer b = new Peer(5);
        Peer c = new Peer(5);
        Peer legacy = new Peer(0);
        int gen = start(a, b, c, legacy);
        b.bind(1);
        c.bind(1);
        int echo = c.probe(1, 0);
        b.send(b.seal(2, 1, movement(gen, 1, c.id)));
        Assertions.assertArrayEquals(movement(gen, 1, b.id), c.packet(Packets.RELAY_STATE));
        Assertions.assertNull(udp.readOutbound());
        Assertions.assertNull(a.tcp.readOutbound());

        now += 500_000_000L;
        c.probe(2, echo);
        b.send(b.seal(2, 2, movement(gen, 2, 0)));
        Assertions.assertArrayEquals(movement(gen, 2, b.id), c.read(2));
        Assertions.assertArrayEquals(movement(gen, 2, b.id), a.packet(Packets.RELAY_STATE));
        byte[] old = ByteBuffer.allocate(39).putInt(b.id).put((byte) 1).put((byte) 2).put((byte) 9).array();
        Assertions.assertArrayEquals(old, legacy.packet(Packets.RELAY));
        Assertions.assertNull(b.tcp.readOutbound());

        // Receiving binds without the downlink echo must not extend UDP.
        now += 2_000_000_000L;
        c.bind(2);
        echo = c.probe(3, 0);
        b.send(b.seal(2, 3, movement(gen, 3, c.id)));
        Assertions.assertArrayEquals(movement(gen, 3, b.id), c.packet(Packets.RELAY_STATE));
        now += 500_000_000L;
        c.probe(4, echo);
        b.send(b.seal(2, 4, movement(gen, 4, c.id)));
        Assertions.assertArrayEquals(movement(gen, 4, b.id), c.read(2));

        // Losing just the uplink also stops delivery, before bind expiration.
        now += 2_000_000_000L;
        b.send(b.seal(2, 5, movement(gen, 5, c.id)));
        Assertions.assertArrayEquals(movement(gen, 5, b.id), c.packet(Packets.RELAY_STATE));
        Assertions.assertNull(udp.readOutbound());
    }

    @Test
    void typedLegacyReceiverAndBlockedUdpUseTcp() {
        Peer a = new Peer(5);
        Peer b = new Peer(5);
        Peer previous = new Peer(3);
        int gen = start(a, b, previous);
        byte[] kinds = {9};
        Party party = a.session.getParty();
        Assertions.assertTrue(party.relay(previous.session, 0, new RelayFrame(previous.session, kinds), kinds));
        a.packet(Packets.RELAY);
        b.packet(Packets.RELAY);
        b.fallback(movement(gen, 1, 0));
        byte[] stamped = movement(gen, 1, b.id);
        Assertions.assertArrayEquals(stamped, a.packet(Packets.RELAY_STATE));
        Assertions.assertArrayEquals(Arrays.copyOfRange(stamped, 8, stamped.length), previous.packet(Packets.RELAY));
        Assertions.assertNull(udp.readOutbound());
        Assertions.assertNull(b.tcp.readOutbound());
    }

    @Test
    void legacyTranslationPreservesForcedReliabilityInTheOutbox() {
        Peer a = new Peer(5);
        Peer b = new Peer(5);
        Peer previous = new Peer(0);
        int gen = start(a, b, previous);
        byte[] data = Arrays.copyOfRange(movement(gen, 1, 0), 12, 48);
        data[1] = (byte) 0xC0;
        RelayFrame frame = new RelayFrame(b.session, data);
        Assertions.assertFalse(frame.legacy(data).isReplaceable());
        Assertions.assertTrue(a.session.getParty().relay(b.session, 0, frame, data));
        byte[] typed = ByteBuffer.allocate(40).putInt(b.id).put(data).array();
        byte[] plain = ByteBuffer.allocate(39).putInt(b.id).put((byte) 1).put((byte) 2).put((byte) 9).array();
        Assertions.assertArrayEquals(typed, a.packet(Packets.RELAY));
        Assertions.assertArrayEquals(plain, previous.packet(Packets.RELAY));
        Assertions.assertNull(udp.readOutbound());
    }

    @Test
    void rebindNeedsANewEchoAndReconnectRetiresOldTraffic() throws Exception {
        Peer a = new Peer(5);
        Peer b = new Peer(5);
        int gen = start(a, b);
        // TLS arrivals use System.nanoTime(). Put the synthetic probes on that clock.
        now = System.nanoTime() - 1_000_000_000L;
        b.bind(1);
        int echo = b.probe(1, 0);
        now += 500_000_000L;
        int previous = b.probe(2, echo);
        a.fallback(movement(gen, 1, b.id));
        Assertions.assertArrayEquals(movement(gen, 1, a.id), b.read(2));
        now += 500_000_000L;
        b.address = new InetSocketAddress("127.0.0.1", 5999);
        b.bind(2);
        echo = b.probe(3, previous);
        a.fallback(movement(gen, 2, b.id));
        Assertions.assertArrayEquals(movement(gen, 2, a.id), b.packet(Packets.RELAY_STATE));
        now += 500_000_000L;
        b.probe(4, echo);
        a.fallback(movement(gen, 3, b.id));
        Assertions.assertArrayEquals(movement(gen, 3, a.id), b.read(2));

        byte[] delayed = b.seal(2, 5, movement(gen, 1, a.id));
        b.keys();
        b.session.getParty().resumed(b.session);
        int next = ByteBuffer.wrap(a.packet(Packets.STATE_GENERATION)).getInt();
        Assertions.assertNotEquals(gen, next);
        Assertions.assertEquals(next, ByteBuffer.wrap(b.packet(Packets.STATE_GENERATION)).getInt());
        b.bind(1);
        b.send(delayed);
        b.fallback(movement(gen, 1, a.id));
        Assertions.assertNull(a.tcp.readOutbound());
        a.fallback(movement(next, 1, b.id));
        Assertions.assertArrayEquals(movement(next, 1, a.id), b.packet(Packets.RELAY_STATE));
        Assertions.assertNull(udp.readOutbound());
    }

    @Test
    void tcpAndUdpShareGenerationsAndSequences() throws Exception {
        Peer a = new Peer(5);
        Peer b = new Peer(5);
        int gen = start(a, b);
        b.bind(1);
        byte[] first = movement(gen, -1, a.id);
        b.fallback(first);
        b.send(b.seal(2, 1, first));
        b.send(b.seal(2, 2, movement(gen, 0, a.id)));
        b.fallback(movement(gen, 0, a.id));
        Assertions.assertArrayEquals(movement(gen, -1, b.id), a.packet(Packets.RELAY_STATE));
        Assertions.assertArrayEquals(movement(gen, 0, b.id), a.packet(Packets.RELAY_STATE));
        Assertions.assertNull(a.tcp.readOutbound());

        a.session.getParty().changeHost(b.session);
        int next = ByteBuffer.wrap(a.packet(Packets.STATE_GENERATION)).getInt();
        Assertions.assertNotEquals(gen, next);
        b.send(b.seal(2, 3, movement(gen, 1, a.id)));
        b.fallback(movement(next, 0, a.id));
        Assertions.assertArrayEquals(movement(next, 0, b.id), a.packet(Packets.RELAY_STATE));
        Assertions.assertEquals(3, b.session.getStats().getDrops(DropReason.STALE));
        Assertions.assertNull(a.tcp.readOutbound());
    }

    @Test
    void unreachableMovementLeavesTheOtherTransportFresh() throws Exception {
        Peer host = new Peer(5);
        Peer sender = new Peer(5);
        Peer outside = new Peer(5);
        int gen = start(host, sender);
        sender.bind(1);

        // The directed send has no recipient. A delayed broadcast still reaches the host.
        sender.fallback(movement(gen, 20, outside.id));
        sender.send(sender.seal(2, 1, movement(gen, 19, 0)));
        Assertions.assertArrayEquals(movement(gen, 19, sender.id), host.packet(Packets.RELAY_STATE));
        sender.send(sender.seal(2, 2, movement(gen, 21, outside.id)));
        sender.fallback(movement(gen, 20, host.id));
        Assertions.assertArrayEquals(movement(gen, 20, sender.id), host.packet(Packets.RELAY_STATE));
        Assertions.assertNull(outside.tcp.readOutbound());
        Assertions.assertEquals(0, sender.session.getStats().getDrops(DropReason.STALE));
        Assertions.assertEquals(0, sender.session.getStats().getDrops(DropReason.INVALID));
    }

    @Test
    void stateRequiresTypedValidatedMovementAndMembership() throws Exception {
        Peer a = new Peer(5);
        Peer b = new Peer(5);
        Peer other = new Peer(5);
        int gen = start(a, b);
        b.bind(1);
        long sequence = 0;
        for (int[] invalid : new int[][]{{12, 1}, {13, 0xC0}, {13, 0x10}, {14, 1}, {15, 7}, {15, 0}, {39, 2}, {39, 1}}) {
            byte[] body = movement(gen, 5, a.id);
            body[invalid[0]] = (byte) invalid[1];
            b.send(b.seal(2, ++sequence, body));
            b.fallback(body);
        }
        b.send(b.seal(2, ++sequence, movement(gen, 5, other.id)));
        other.fallback(movement(gen, 5, a.id));
        b.fallback(Arrays.copyOf(movement(gen, 5, a.id), 1163));
        Assertions.assertNull(a.tcp.readOutbound());
        Assertions.assertNull(other.tcp.readOutbound());
        b.send(b.seal(2, ++sequence, movement(gen, 5, a.id)));
        Assertions.assertArrayEquals(movement(gen, 5, b.id), a.packet(Packets.RELAY_STATE));
    }

    @Test
    void serialWindowHandlesWrapReorderingAndHalfRange() {
        StateWindow window = new StateWindow();
        Assertions.assertTrue(window.accept(-2, 0));
        Assertions.assertTrue(window.accept(0, 0));
        Assertions.assertFalse(window.accept(-1, 0));
        Assertions.assertTrue(window.accept(-1, 1));
        Assertions.assertFalse(window.accept(0, 1));
        Assertions.assertFalse(window.accept(Integer.MIN_VALUE, 0));
        Assertions.assertTrue(window.accept(64, 0));
        Assertions.assertFalse(window.accept(0, 1));
        Assertions.assertTrue(window.accept(1, 1));
    }

    @Test
    void legacyScorePairSurvivesReorderedHostState() throws Exception {
        Peer host = new Peer(5);
        Peer old = new Peer(0);
        Party party = new Party("ABC", host.session, "", "rac3-60-1", 9);
        host.session.setParty(party);
        old.session.setParty(party);
        party.add(old.session);
        party.admit(old.session);
        byte[] wide = new byte[745];
        wide[0] = 4;
        wide[4] = 1;
        wide[744] = 3;
        Arrays.fill(wide, 453, 485, (byte) -1);
        Assertions.assertTrue(party.relay(host.session, 0, new RelayFrame(host.session, wide), wide));
        ByteBuffer base = ByteBuffer.allocate(441);
        base.put((byte) 2).putInt(1).putInt(1).putInt(-1).putInt(0);
        base.putInt(437, 3).order(ByteOrder.LITTLE_ENDIAN).putShort(397, (short) 41);
        Arrays.fill(base.array(), 243, 257, (byte) -1);
        Assertions.assertTrue(party.relay(host.session, 0, new RelayFrame(host.session, base.array()), base.array()));
        old.packet(Packets.RELAY);
        old.packet(Packets.RELAY);
        party.setState(MatchState.STARTED, false);
        int gen = ByteBuffer.wrap(host.packet(Packets.STATE_GENERATION)).getInt();
        host.bind(1);

        byte[] scores = new byte[11];
        scores[0] = 5;
        scores[1] = 9;
        Assertions.assertTrue(party.relay(host.session, 0, new RelayFrame(host.session, scores), scores));
        host.send(host.seal(2, 1, movement(gen, 1, 0)));
        byte[] end = new byte[107];
        end[0] = 1;
        end[1] = 2;
        end[2] = 5;
        end[15] = (byte) 0x82;
        Assertions.assertTrue(party.relay(host.session, 0, new RelayFrame(host.session, end), end));
        Assertions.assertEquals(5, old.packet(Packets.RELAY)[4]);
        Assertions.assertEquals(5, old.packet(Packets.RELAY)[6]);
        Assertions.assertNull(old.tcp.readOutbound());
        Assertions.assertEquals(1, old.session.getStats().getDrops(DropReason.COMPANION));
    }

    @Test
    void bindMoveReplayAndRekey() throws Exception {
        Peer peer = new Peer();
        byte[] old = peer.seal(0, 1, new byte[]{1});
        byte[] damaged = old.clone();
        damaged[22] ^= 1;
        peer.send(damaged);
        Assertions.assertNull(udp.readOutbound());
        peer.bind(1);
        now += 200_000_000L;
        peer.address = new InetSocketAddress("127.0.0.1", 6000);
        peer.send(old);
        Assertions.assertNull(udp.readOutbound());
        peer.bind(3);
        now += 200_000_000L;
        peer.send(peer.seal(0, 2, new byte[]{1}));
        Assertions.assertNull(udp.readOutbound());
        peer.keys();
        peer.send(old);
        Assertions.assertNull(udp.readOutbound());
        peer.bind(1);
    }

    @Test
    void privateRoutingRateAndMute() throws Exception {
        Peer a = new Peer();
        Peer b = new Peer();
        Peer c = new Peer();
        Party party = new Party("ABC", a.session, "", "rac3-60-1", 8);
        a.session.setParty(party);
        b.session.setParty(party);
        c.session.setParty(new Party("DEF", c.session, "", "rac3-60-1", 8));
        party.add(b.session);
        party.admit(b.session);
        int revision = a.revision(party);
        a.bind(1);
        b.bind(1);
        c.bind(1);
        byte[] voice = ByteBuffer.allocate(358).putInt(revision).putInt(8).put((byte) 7).array();
        a.send(a.seal(1, 1, Arrays.copyOf(voice, 359)));
        Assertions.assertNull(udp.readOutbound());
        for (int i = 1; i <= 30; i++) {
            byte[] wire = a.seal(1, i, voice);
            a.send(wire);
            Assertions.assertArrayEquals(ByteBuffer.allocate(362).putInt(a.id).put(voice).array(), b.read(1));
            a.send(wire);
            Assertions.assertNull(udp.readOutbound());
        }
        a.send(a.seal(1, 31, voice));
        Assertions.assertNull(udp.readOutbound());
        now += 1_000_000_000L;
        a.session.setVoiceMuted(true);
        a.send(a.seal(1, 32, voice));
        Assertions.assertArrayEquals(new byte[]{2}, a.read(3));
        Assertions.assertNull(udp.readOutbound());
        a.session.setVoiceMuted(false);
        party.publishRoster();
        a.send(a.seal(1, 33, voice));
        Assertions.assertNull(udp.readOutbound());
    }

    @Test
    void eachListenerNeedsItsOwnLiveBinding() throws Exception {
        Peer a = new Peer();
        Peer b = new Peer();
        Peer c = new Peer();
        Party party = new Party("ABC", a.session, "", "rac3-60-1", 8);
        for (Peer peer : List.of(b, c)) {
            peer.session.setParty(party);
            party.add(peer.session);
            party.admit(peer.session);
        }
        int revision = a.revision(party);
        byte[] audio = ByteBuffer.allocate(9).putInt(revision).putInt(1).put((byte) 7).array();
        byte[] expected = ByteBuffer.allocate(13).putInt(a.id).put(audio).array();
        a.bind(1);
        b.bind(1);
        c.bind(1);
        a.send(a.seal(1, 1, audio));
        Assertions.assertArrayEquals(expected, b.read(1));
        Assertions.assertArrayEquals(expected, c.read(1));
        Assertions.assertNull(udp.readOutbound());

        // A local opt-out takes effect even immediately after binding.
        c.send(c.seal(0, 2, new byte[]{0}));
        Assertions.assertEquals(2, ByteBuffer.wrap(c.read(0)).getLong());
        a.send(a.seal(1, 2, audio));
        Assertions.assertArrayEquals(expected, b.read(1));
        Assertions.assertNull(udp.readOutbound());

        now += 6_000_000_000L;
        a.bind(2);
        a.send(a.seal(1, 3, audio));
        Assertions.assertNull(udp.readOutbound());
        c.bind(3);
        a.send(a.seal(1, 4, audio));
        Assertions.assertArrayEquals(expected, c.read(1));
        Assertions.assertNull(udp.readOutbound());
    }

    @Test
    void teamSwitchAndMixedConsole() throws Exception {
        Peer a = new Peer();
        Peer b = new Peer();
        b.session.setPlayers(2);
        Party party = new Party("ABC", a.session, "", "rac3-60-1", 8);
        a.session.setParty(party);
        b.session.setParty(party);
        party.add(b.session);
        party.admit(b.session);
        party.setState(MatchState.STARTED, false);
        a.tcp.readOutbound();
        b.tcp.readOutbound();
        a.bind(1);
        b.bind(1);
        int previous = 0;
        for (int step = 1; step <= 4; step++) {
            ByteBuffer data = ByteBuffer.allocate(441);
            data.put((byte) 2).putInt(1).putInt(1).putInt(-1).putInt(0).putInt(437, step);
            data.order(ByteOrder.LITTLE_ENDIAN);
            data.putShort(397, (short) 41);
            for (int i = 0; i < 8; i++) data.putShort(241 + i * 2, (short) -1);
            data.putShort(241, (short) 0).putShort(245, (short) 1).putShort(249, (short) 1);
            if (step >= 2) data.putShort(229, (short) 1);
            if (step >= 3) data.putShort(233, (short) 1);
            if (step == 4) data.putShort(225, (short) 1);
            Assertions.assertTrue(party.relay(a.session, 0, new RelayFrame(a.session, data.array()), data.array()));
            a.tcp.readOutbound();
            OutgoingPacket audience = a.tcp.readOutbound();
            int revision = ByteBuffer.wrap(audience.toByteArray()).getInt(1);
            a.send(a.seal(1, step * 2L, ByteBuffer.allocate(10).putInt(previous).array()));
            Assertions.assertNull(udp.readOutbound());
            a.send(a.seal(1, step * 2L + 1, ByteBuffer.allocate(10).putInt(revision).array()));
            if (step == 1 || step == 4) Assertions.assertEquals(a.id, ByteBuffer.wrap(b.read(1)).getInt());
            Assertions.assertNull(udp.readOutbound());
            previous = revision;
        }
    }

}
