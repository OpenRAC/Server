package com.openrac.server.net.datagrams;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.utils.Clock;
import com.openrac.server.SecureTestCase;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.rac3.RoomSettings;
import com.openrac.server.game.relay.DropReason;
import com.openrac.server.game.relay.RelayFrame;
import com.openrac.server.system.constants.RelayConstants;

import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * Checks the encrypted datagram path: its setup over TLS, its bindings and probes, and when movement
 * falls back to TCP.
 */

@DisplayName("Secure Link Tests")
class SecureLinkTests extends SecureTestCase {
    @Nested
    @DisplayName("Path Tests")
    class PathTests {
        @Test
        @DisplayName("Binds move the endpoint, replays are refused and keys rotate")
        void testBind() throws Exception {
            SecurePeer peer = new SecurePeer();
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
        @DisplayName("A delayed bind cannot undo the newer endpoint or its listen flag")
        void testDelayedBind() throws Exception {
            SecurePeer peer = new SecurePeer();
            SecureLink link = peer.session.getDatagrams().getSecure();
            InetSocketAddress previous = peer.address;
            ByteBuf wire = Unpooled.wrappedBuffer(peer.seal(0, 1, new byte[]{0}));
            ByteBuf body = Unpooled.buffer(1);

            try {
                // The first loop pauses after accepting the old bind.
                SecureHeader header = SecureHeader.read(wire);
                Assertions.assertTrue(link.open(header, wire, body));
                peer.address = new InetSocketAddress("127.0.0.1", 6000);
                peer.bind(2);

                // Turning voice off normally bypasses the spacing between binds.
                link.bind(udp, previous, header.sequence(), body.getByte(0), now);
                Assertions.assertTrue(link.isBoundTo(peer.address, now));
                Assertions.assertTrue(link.isListening(now));
                Assertions.assertNull(udp.readOutbound());
            } finally {
                body.release();
                wire.release();
            }
        }

        @Test
        @DisplayName("Of two copies that reach two loops at once only one counts")
        void testLoops() throws Exception {
            SecurePeer peer = new SecurePeer();
            SecureLink link = peer.session.getDatagrams().getSecure();

            for (int i = 1; i <= 500; i++) {
                byte[] wire = peer.seal(0, i, new byte[]{1});
                AtomicInteger taken = new AtomicInteger();
                CyclicBarrier together = new CyclicBarrier(2);
                List<Thread> loops = Stream.generate(() -> Thread.ofPlatform().unstarted(() -> {
                    ByteBuf datagram = Unpooled.wrappedBuffer(wire);
                    SecureHeader header = SecureHeader.read(datagram);

                    Assertions.assertDoesNotThrow(() -> together.await());
                    // Decrypting takes both about as long.
                    if (link.open(header, datagram, Unpooled.buffer(1))) taken.incrementAndGet();
                })).limit(2).toList();

                loops.forEach(Thread::start);
                for (Thread loop : loops) loop.join();
                Assertions.assertEquals(1, taken.get());
            }
        }

        @Test
        @DisplayName("Each downlink is independent, and legacy receivers get the broadcast")
        void testDownlink() throws Exception {
            SecurePeer host = new SecurePeer(5);
            SecurePeer member = new SecurePeer(5);
            SecurePeer other = new SecurePeer(5);
            SecurePeer legacy = new SecurePeer(0);
            int gen = start(host, member, other, legacy);
            member.bind(1);
            other.bind(1);
            int echo = other.probe(1, 0);
            member.send(member.seal(2, 1, createMovement(gen, 1, other.id)));
            Assertions.assertArrayEquals(createMovement(gen, 1, member.id), other.packet(Packets.RELAY_STATE));
            Assertions.assertNull(udp.readOutbound());
            Assertions.assertNull(host.tcp.readOutbound());

            now += 500_000_000L;
            other.probe(2, echo);
            member.send(member.seal(2, 2, createMovement(gen, 2, 0)));
            Assertions.assertArrayEquals(createMovement(gen, 2, member.id), other.read(2));
            Assertions.assertArrayEquals(createMovement(gen, 2, member.id), host.packet(Packets.RELAY_STATE));
            byte[] old = ByteBuffer.allocate(39).putInt(member.id).put((byte) 1).put((byte) 2).put((byte) 9).array();
            Assertions.assertArrayEquals(old, legacy.packet(Packets.RELAY));
            Assertions.assertNull(member.tcp.readOutbound());

            // Receiving binds without the downlink echo must not extend UDP.
            now += 2_000_000_000L;
            other.bind(2);
            echo = other.probe(3, 0);
            member.send(member.seal(2, 3, createMovement(gen, 3, other.id)));
            Assertions.assertArrayEquals(createMovement(gen, 3, member.id), other.packet(Packets.RELAY_STATE));
            now += 500_000_000L;
            other.probe(4, echo);
            member.send(member.seal(2, 4, createMovement(gen, 4, other.id)));
            Assertions.assertArrayEquals(createMovement(gen, 4, member.id), other.read(2));

            // Losing just the uplink also stops delivery, before bind expiration.
            now += 2_000_000_000L;
            member.send(member.seal(2, 5, createMovement(gen, 5, other.id)));
            Assertions.assertArrayEquals(createMovement(gen, 5, member.id), other.packet(Packets.RELAY_STATE));
            Assertions.assertNull(udp.readOutbound());
        }

        @Test
        @DisplayName("A rebind needs a new echo, and a reconnect retires old traffic")
        void testRebind() throws Exception {
            SecurePeer host = new SecurePeer(5);
            SecurePeer member = new SecurePeer(5);
            int gen = start(host, member);
            // TLS arrivals use System.nanoTime(). Put the synthetic probes on that clock.
            now = System.nanoTime() - 1_000_000_000L;
            member.bind(1);
            int echo = member.probe(1, 0);
            now += 500_000_000L;
            int previous = member.probe(2, echo);
            host.fallback(createMovement(gen, 1, member.id));
            Assertions.assertArrayEquals(createMovement(gen, 1, host.id), member.read(2));
            now += 500_000_000L;
            member.address = new InetSocketAddress("127.0.0.1", 5999);
            member.bind(2);
            echo = member.probe(3, previous);
            host.fallback(createMovement(gen, 2, member.id));
            Assertions.assertArrayEquals(createMovement(gen, 2, host.id), member.packet(Packets.RELAY_STATE));
            now += 500_000_000L;
            member.probe(4, echo);
            host.fallback(createMovement(gen, 3, member.id));
            Assertions.assertArrayEquals(createMovement(gen, 3, host.id), member.read(2));

            byte[] delayed = member.seal(2, 5, createMovement(gen, 1, host.id));
            member.keys();
            member.session.getParty().resume(member.session);
            int next = ByteBuffer.wrap(host.packet(Packets.STATE_GENERATION)).getInt();
            Assertions.assertNotEquals(gen, next);
            Assertions.assertEquals(next, ByteBuffer.wrap(member.packet(Packets.STATE_GENERATION)).getInt());
            member.bind(1);
            member.send(delayed);
            member.fallback(createMovement(gen, 1, host.id));
            Assertions.assertNull(host.tcp.readOutbound());
            host.fallback(createMovement(next, 1, member.id));
            Assertions.assertArrayEquals(createMovement(next, 1, host.id), member.packet(Packets.RELAY_STATE));
            Assertions.assertNull(udp.readOutbound());
        }

        @Test
        @DisplayName("Repeats need relay state, the extension and the operator's leave")
        void testRepeats() {
            SecurePeer peer = new SecurePeer(0x8005);

            Assertions.assertTrue(peer.session.getDatagrams().getSecure().hasRepeats());
            Assertions.assertEquals(5, LinkExtensions.negotiate(peer.session, false, true));
            Assertions.assertFalse(new SecurePeer(5).session.getDatagrams().getSecure().hasRepeats());
            peer.session.getClient().setExtensions(0x8001);
            Assertions.assertEquals(1, LinkExtensions.negotiate(peer.session, true, true));
        }

        @Test
        @DisplayName("The short form needs repeats, the extension and the operator's leave")
        void testCompact() {
            SecurePeer peer = new SecurePeer(0x28005);

            Assertions.assertTrue(peer.session.getDatagrams().getSecure().isCompact());
            Assertions.assertFalse(new SecurePeer(0x8005).session.getDatagrams().getSecure().isCompact());
            Assertions.assertEquals(0x8005, LinkExtensions.negotiate(peer.session, true, false));
            Assertions.assertEquals(5, LinkExtensions.negotiate(peer.session, false, true));
            peer.session.getClient().setExtensions(0x20005);
            Assertions.assertEquals(5, LinkExtensions.negotiate(peer.session, true, true));
        }

        @Test
        @DisplayName("A part of a movement packet goes only to a game with repeats")
        void testParts() throws Exception {
            SecurePeer host = new SecurePeer(0x8005);
            SecurePeer member = new SecurePeer(0x8005);
            SecurePeer older = new SecurePeer(5);
            int gen = start(host, member, older);
            byte[] part = createMovement(gen, 1, 0);
            part[39] = RelayConstants.STREAM_PART;

            host.fallback(part);
            host.fallback(createMovement(gen, 2, 0));

            Assertions.assertEquals(RelayConstants.STREAM_PART, member.packet(Packets.RELAY_STATE)[39]);
            Assertions.assertArrayEquals(createMovement(gen, 2, host.id), member.packet(Packets.RELAY_STATE));
            Assertions.assertArrayEquals(createMovement(gen, 2, host.id), older.packet(Packets.RELAY_STATE));
            Assertions.assertNull(older.tcp.readOutbound());
        }

        @Test
        @DisplayName("Parts that never become whole still count as movement")
        void testLoneParts() throws Exception {
            SecurePeer host = new SecurePeer(0x8005);
            SecurePeer member = new SecurePeer(0x8005);
            int gen = start(host, member);
            byte[] part = createMovement(gen, 1, 0);
            part[39] = RelayConstants.STREAM_PART;

            Assertions.assertFalse(host.session.getEvidence().getMovement().isActive(gen, Clock.now()));
            host.fallback(part);
            Assertions.assertEquals(RelayConstants.STREAM_PART, member.packet(Packets.RELAY_STATE)[39]);
            Assertions.assertTrue(host.session.getEvidence().getMovement().isActive(gen, Clock.now()));
        }

        @Test
        @DisplayName("A part of a movement packet is refused among the events, the whole one is not")
        void testUnstampedPart() throws Exception {
            SecurePeer host = new SecurePeer(0x8005);
            SecurePeer older = new SecurePeer(5);
            int gen = start(host, older);
            byte[] whole = Arrays.copyOfRange(createMovement(gen, 1, 0), 12, 48);
            byte[] part = whole.clone();
            part[27] = RelayConstants.STREAM_PART;
            Party party = host.session.getParty();

            Assertions.assertFalse(party.getRelay().relay(host.session, 0, new RelayFrame(host.session, part), part));
            Assertions.assertNull(older.tcp.readOutbound());
            Assertions.assertTrue(party.getRelay().relay(host.session, 0, new RelayFrame(host.session, whole), whole));
            older.packet(Packets.RELAY);
        }

        @Test
        @DisplayName("A probe is no sign of life, movement is")
        void testPresence() throws Exception {
            SecurePeer host = new SecurePeer(5);
            SecurePeer member = new SecurePeer(5);
            int gen = start(host, member);
            long before = member.session.getPresence().getActivity();

            member.bind(1);
            member.probe(1, 0);
            Assertions.assertEquals(before, member.session.getPresence().getActivity());
            member.send(member.seal(2, 2, createMovement(gen, 1, host.id)));
            Assertions.assertEquals(before + 1, member.session.getPresence().getActivity());
        }

        @Test
        @DisplayName("Typed legacy receivers and blocked UDP use TCP")
        void testTcpFallback() {
            SecurePeer host = new SecurePeer(5);
            SecurePeer member = new SecurePeer(5);
            SecurePeer previous = new SecurePeer(3);
            int gen = start(host, member, previous);
            byte[] kinds = {9};
            Party party = host.session.getParty();
            Assertions.assertTrue(party.getRelay().relay(previous.session, 0, new RelayFrame(previous.session, kinds), kinds));
            host.packet(Packets.RELAY);
            member.packet(Packets.RELAY);
            member.fallback(createMovement(gen, 1, 0));
            byte[] stamped = createMovement(gen, 1, member.id);
            Assertions.assertArrayEquals(stamped, host.packet(Packets.RELAY_STATE));
            Assertions.assertArrayEquals(Arrays.copyOfRange(stamped, 8, stamped.length), previous.packet(Packets.RELAY));
            Assertions.assertNull(udp.readOutbound());
            Assertions.assertNull(member.tcp.readOutbound());
        }
    }

    @Nested
    @DisplayName("State Tests")
    class StateTests {
        @Test
        @DisplayName("TCP and UDP share generations and sequences")
        void testSharedSequences() throws Exception {
            SecurePeer host = new SecurePeer(5);
            SecurePeer member = new SecurePeer(5);
            int gen = start(host, member);
            member.bind(1);
            byte[] first = createMovement(gen, -1, host.id);
            member.fallback(first);
            member.send(member.seal(2, 1, first));
            member.send(member.seal(2, 2, createMovement(gen, 0, host.id)));
            member.fallback(createMovement(gen, 0, host.id));
            Assertions.assertArrayEquals(createMovement(gen, -1, member.id), host.packet(Packets.RELAY_STATE));
            Assertions.assertArrayEquals(createMovement(gen, 0, member.id), host.packet(Packets.RELAY_STATE));
            Assertions.assertNull(host.tcp.readOutbound());

            host.session.getParty().changeHost(member.session);
            int next = ByteBuffer.wrap(host.packet(Packets.STATE_GENERATION)).getInt();
            Assertions.assertNotEquals(gen, next);
            member.send(member.seal(2, 3, createMovement(gen, 1, host.id)));
            member.fallback(createMovement(next, 0, host.id));
            Assertions.assertArrayEquals(createMovement(next, 0, member.id), host.packet(Packets.RELAY_STATE));
            Assertions.assertEquals(3, member.session.getRelay().getStats().getDrops(DropReason.STALE));
            Assertions.assertNull(host.tcp.readOutbound());
        }

        @Test
        @DisplayName("Unreachable movement leaves the other transport fresh")
        void testUnreachable() throws Exception {
            SecurePeer host = new SecurePeer(5);
            SecurePeer sender = new SecurePeer(5);
            SecurePeer outside = new SecurePeer(5);
            int gen = start(host, sender);
            sender.bind(1);

            /* The directed send has no recipient.
             * A delayed broadcast still reaches the host. */
            sender.fallback(createMovement(gen, 20, outside.id));
            sender.send(sender.seal(2, 1, createMovement(gen, 19, 0)));
            Assertions.assertArrayEquals(createMovement(gen, 19, sender.id), host.packet(Packets.RELAY_STATE));
            sender.send(sender.seal(2, 2, createMovement(gen, 21, outside.id)));
            sender.fallback(createMovement(gen, 20, host.id));
            Assertions.assertArrayEquals(createMovement(gen, 20, sender.id), host.packet(Packets.RELAY_STATE));
            Assertions.assertNull(outside.tcp.readOutbound());
            Assertions.assertEquals(0, sender.session.getRelay().getStats().getDrops(DropReason.STALE));
            Assertions.assertEquals(0, sender.session.getRelay().getStats().getDrops(DropReason.INVALID));
        }

        @Test
        @DisplayName("State needs typed, validated movement and membership")
        void testStateValidation() throws Exception {
            SecurePeer host = new SecurePeer(5);
            SecurePeer member = new SecurePeer(5);
            SecurePeer other = new SecurePeer(5);
            int gen = start(host, member);
            member.bind(1);
            long sequence = 0;
            for (int[] invalid : new int[][]{{12, 1}, {13, 0xC0}, {13, 0x10}, {14, 1}, {15, 7}, {15, 0}, {39, 2}, {39, 1}}) {
                byte[] body = createMovement(gen, 5, host.id);
                body[invalid[0]] = (byte) invalid[1];
                member.send(member.seal(2, ++sequence, body));
                member.fallback(body);
            }
            member.send(member.seal(2, ++sequence, createMovement(gen, 5, other.id)));
            other.fallback(createMovement(gen, 5, host.id));
            member.fallback(Arrays.copyOf(createMovement(gen, 5, host.id), 1163));
            Assertions.assertNull(host.tcp.readOutbound());
            Assertions.assertNull(other.tcp.readOutbound());
            member.send(member.seal(2, ++sequence, createMovement(gen, 5, host.id)));
            Assertions.assertArrayEquals(createMovement(gen, 5, member.id), host.packet(Packets.RELAY_STATE));
        }

        @Test
        @DisplayName("Legacy translation keeps forced reliability in the outbox")
        void testLegacyReliability() {
            SecurePeer host = new SecurePeer(5);
            SecurePeer member = new SecurePeer(5);
            SecurePeer previous = new SecurePeer(0);
            int gen = start(host, member, previous);
            byte[] data = Arrays.copyOfRange(createMovement(gen, 1, 0), 12, 48);
            data[1] = (byte) 0xC0;
            RelayFrame frame = new RelayFrame(member.session, data);
            Assertions.assertFalse(frame.createLegacy(data).isReplaceable());
            Assertions.assertTrue(host.session.getParty().getRelay().relay(member.session, 0, frame, data));
            byte[] typed = ByteBuffer.allocate(40).putInt(member.id).put(data).array();
            byte[] plain = ByteBuffer.allocate(39).putInt(member.id).put((byte) 1).put((byte) 2).put((byte) 9).array();
            Assertions.assertArrayEquals(typed, host.packet(Packets.RELAY));
            Assertions.assertArrayEquals(plain, previous.packet(Packets.RELAY));
            Assertions.assertNull(udp.readOutbound());
        }

        @Test
        @DisplayName("A legacy score pair survives reordered host state")
        void testScorePair() throws Exception {
            SecurePeer host = new SecurePeer(5);
            SecurePeer old = new SecurePeer(0);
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
            RoomSettings.send(party, host.session, wide);
            RoomSettings.send(party, host.session, RoomSettings.create(3, 41, 0, 0));
            old.packet(Packets.RELAY);
            old.packet(Packets.RELAY);
            party.setState(MatchState.STARTED, false);
            int gen = ByteBuffer.wrap(host.packet(Packets.STATE_GENERATION)).getInt();
            host.bind(1);

            byte[] scores = new byte[11];
            scores[0] = 5;
            scores[1] = 9;
            Assertions.assertTrue(party.getRelay().relay(host.session, 0, new RelayFrame(host.session, scores), scores));
            host.send(host.seal(2, 1, createMovement(gen, 1, 0)));
            byte[] end = new byte[107];
            end[0] = 1;
            end[1] = 2;
            end[2] = 5;
            end[15] = (byte) 0x82;
            Assertions.assertTrue(party.getRelay().relay(host.session, 0, new RelayFrame(host.session, end), end));
            Assertions.assertEquals(5, old.packet(Packets.RELAY)[4]);
            Assertions.assertEquals(5, old.packet(Packets.RELAY)[6]);
            Assertions.assertNull(old.tcp.readOutbound());
            Assertions.assertEquals(1, old.session.getRelay().getStats().getDrops(DropReason.COMPANION));
        }
    }
}
