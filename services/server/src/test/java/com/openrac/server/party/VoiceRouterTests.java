package com.openrac.server.party;

import com.openrac.server.net.SecureDatagram;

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

/** Exercise the TLS setup packet and the actual UDP router without a listening socket. */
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
            peers.add(this);
            SessionRegistry.add(session);
            session.enableChat(true);
            session.setExtensions(3);
            SecureDatagram.offer(session);
            Assertions.assertNull(tcp.readOutbound());
            session.identify("test", "", "a".repeat(64), 0);
            session.setCard(new PlayerCard(1, "", 0, "1", "abc", false, "none", false));
            keys();
        }

        void keys() {
            SecureDatagram.offer(session);
            OutgoingPacket setup = tcp.readOutbound();
            ByteBuffer packet = ByteBuffer.wrap(setup.toByteArray());
            Assertions.assertEquals(20, packet.get());
            Assertions.assertEquals(1, packet.get());
            Assertions.assertEquals(3, packet.getInt());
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
            send(seal(0, seq, new byte[]{1}));
            Assertions.assertEquals(seq, ByteBuffer.wrap(read(0)).getLong());
        }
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
