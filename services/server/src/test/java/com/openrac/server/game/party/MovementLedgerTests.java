package com.openrac.server.game.party;

import io.netty.channel.Channel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.SecureTestCase;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.server.controllers.RelayController;
import com.openrac.server.game.relay.Downlink;
import com.openrac.server.game.relay.DropReason;
import com.openrac.server.game.relay.RelayFrame;
import com.openrac.server.game.relay.RelayStats;
import com.openrac.server.game.relay.SessionRelay;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.datagrams.SecureLink;
import com.openrac.server.system.constants.RelayConstants;
import com.openrac.server.system.constants.RepeatConstants;

import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Checks that movement lost on the way comes back with the next datagram, once and in order.
 */

@DisplayName("Movement Ledger Tests")
class MovementLedgerTests extends SecureTestCase {
    private static final int REPEATS = 5 | CapabilityConstants.EXT_STATE_REPEAT;

    @Nested
    @DisplayName("Uplink Tests")
    class UplinkTests {
        @Test
        @DisplayName("A lost datagram is repaired once, and its late copy changes nothing")
        void testLoss() throws Exception {
            SecurePeer host = new SecurePeer(5);
            SecurePeer member = new SecurePeer(REPEATS);
            int gen = start(host, member);
            byte[][] samples = createSamples(gen, 1, 3, host.id);
            RelayStats stats = member.session.getRelay().getStats();

            member.bind(1);
            send(member, samples[0]);
            // The datagram with only the first two never came.
            send(member, samples);
            send(member, samples[0], samples[1]);

            for (int i = 1; i <= 3; i++) Assertions.assertArrayEquals(createMovement(gen, i, member.id), host.packet(Packets.RELAY_STATE));

            Assertions.assertNull(host.tcp.readOutbound());
            Assertions.assertEquals(3, stats.getRepeats());
            Assertions.assertEquals(1, stats.getRepairs());
            Assertions.assertEquals(3, stats.getFramesIn());
            Assertions.assertEquals(0, stats.getDrops(DropReason.STALE));
        }

        @Test
        @DisplayName("A newer sample on the other thread waits until the older one is relayed")
        void testThreads() throws Exception {
            SecurePeer host = new SecurePeer(5);
            SecurePeer member = new SecurePeer(REPEATS, OvertakenSession::new);
            int gen = start(host, member);

            member.bind(1);

            byte[] wire = member.seal(2, ++sealed, createBundle(new int[0], createMovement(gen, 2, host.id)));
            Thread rival = new Thread(() -> member.send(wire));

            ((OvertakenSession) member.session).rival = rival;
            member.fallback(createMovement(gen, 1, host.id));
            rival.join(10_000);
            Assertions.assertFalse(rival.isAlive());

            for (int i = 1; i <= 2; i++) Assertions.assertArrayEquals(createMovement(gen, i, member.id), host.packet(Packets.RELAY_STATE));

            Assertions.assertEquals(0, member.session.getRelay().getStats().take().getDropped());
        }

        @Test
        @DisplayName("Both local players of a console share the repeats")
        void testLocals() {
            SecurePeer member = new SecurePeer(REPEATS);
            MovementLedger ledger = new MovementLedger();

            ledger.begin(4, List.of(member.session));

            for (int i = 1; i <= 4; i++) {
                Assertions.assertTrue(ledger.claim(member.session, 4, i, i < 4));
                Assertions.assertTrue(ledger.accept(member.session, 4, i, i & 1));
            }

            Assertions.assertFalse(ledger.claim(member.session, 4, 3, true));
        }

        @Test
        @DisplayName("A refused sample is refused once and confirmed")
        void testRefused() throws Exception {
            SecurePeer host = new SecurePeer(REPEATS);
            SecurePeer member = new SecurePeer(REPEATS);
            int gen = start(host, member);
            byte[][] samples = createSamples(gen, 1, 2, host.id);

            openPath(member);
            samples[0][14] = 1;
            send(member, samples[0]);
            send(member, samples);
            send(member, samples);
            Assertions.assertEquals(1, member.session.getRelay().getStats().getDrops(DropReason.INVALID));
            Assertions.assertArrayEquals(createMovement(gen, 2, member.id), host.packet(Packets.RELAY_STATE));

            host.fallback(createMovement(gen, 1, member.id));
            Bundle bundle = read(member);
            Assertions.assertArrayEquals(new int[] {0, gen, 2}, bundle.ack());
        }

        @Test
        @DisplayName("A sample that came by TCP is a repeat by UDP, and the other way round")
        void testBothPaths() throws Exception {
            SecurePeer host = new SecurePeer(5);
            SecurePeer member = new SecurePeer(REPEATS);
            int gen = start(host, member);
            byte[][] samples = createSamples(gen, 1, 2, host.id);

            member.bind(1);
            member.fallback(samples[0]);
            send(member, samples);
            member.fallback(samples[1]);
            host.packet(Packets.RELAY_STATE);
            Assertions.assertArrayEquals(createMovement(gen, 2, member.id), host.packet(Packets.RELAY_STATE));
            Assertions.assertNull(host.tcp.readOutbound());
            Assertions.assertEquals(0, member.session.getRelay().getStats().take().getDropped());
        }

        @Test
        @DisplayName("Repeating one sample spends datagrams but only one movement frame")
        void testDatagramLimit() throws Exception {
            SecurePeer host = new SecurePeer(5);
            SecurePeer member = new SecurePeer(REPEATS);
            int generation = start(host, member);
            byte[] sample = createMovement(generation, 1, host.id);
            RelayStats stats = member.session.getRelay().getStats();
            int sent = RelayConstants.DATA_BURST * 2;

            member.bind(1);
            for (int i = 0; i < sent; i++) send(member, sample);

            long refused = stats.getLosses().getOrDefault("UDP_RATE", 0L);

            Assertions.assertTrue(refused > 0);
            Assertions.assertEquals(1, stats.getFramesIn());
            Assertions.assertEquals(sent - 1 - refused, stats.getRepeats());
            Assertions.assertEquals(0, stats.getDrops(DropReason.RATE));
            Assertions.assertArrayEquals(createMovement(generation, 1, member.id), host.packet(Packets.RELAY_STATE));
            Assertions.assertNull(host.tcp.readOutbound());
        }

        @Test
        @DisplayName("A malformed bundle moves nothing, nor does one without the extension")
        void testMalformed() throws Exception {
            SecurePeer host = new SecurePeer(5);
            SecurePeer member = new SecurePeer(REPEATS);
            SecurePeer plain = new SecurePeer(5);
            int gen = start(host, member, plain);
            byte[] body = createBundle(new int[0], createMovement(gen, 1, host.id));

            member.bind(1);
            plain.bind(1);
            member.send(member.seal(2, ++sealed, Arrays.copyOf(body, body.length + 1)));
            plain.send(plain.seal(2, ++sealed, body));
            Assertions.assertNull(host.tcp.readOutbound());
            Assertions.assertEquals(1L, member.session.getRelay().getStats().getLosses().get("UDP_BUNDLE"));
            Assertions.assertEquals(1, plain.session.getRelay().getStats().take().getDropped());
        }
    }

    @Nested
    @DisplayName("Downlink Tests")
    class DownlinkTests {
        @Test
        @DisplayName("Samples repeat until confirmed, and a lost ack only makes the datagram longer")
        void testAcks() throws Exception {
            SecurePeer host = new SecurePeer(5);
            SecurePeer member = new SecurePeer(REPEATS);
            int gen = start(host, member);

            openPath(member);

            for (int i = 1; i <= 3; i++) {
                host.fallback(createMovement(gen, i, member.id));
                Assertions.assertArrayEquals(IntStream.rangeClosed(1, i).toArray(), read(member).sequences());
            }

            // An ack of something never sent confirms nothing.
            confirm(member, host, gen, 9);
            confirm(member, host, gen, 2);
            host.fallback(createMovement(gen, 4, member.id));

            Bundle bundle = read(member);

            Assertions.assertArrayEquals(new int[] {3, 4}, bundle.sequences());
            Assertions.assertArrayEquals(createMovement(gen, 4, host.id), bundle.samples().getLast());
        }

        @Test
        @DisplayName("Lost probes alone do not take repeated movement off UDP")
        void testLostProbes() throws Exception {
            SecurePeer host = new SecurePeer(REPEATS);
            SecurePeer member = new SecurePeer(REPEATS);
            SecureLink link = member.session.getDatagrams().getSecure();

            start(host, member);
            openPath(member);
            Assertions.assertTrue(link.isConfirmed(now));

            now += 5_000_000_000L;
            Assertions.assertFalse(link.isConfirmed(now));
            Assertions.assertTrue(link.sendState(() -> new byte[16], now));

            // The bind is stale by now.
            now += 1_000_000_000L;
            Assertions.assertFalse(link.sendState(() -> new byte[16], now));
        }

        @Test
        @DisplayName("The bits that tell a part's ticks are no buttons")
        void testPartTicks() throws Exception {
            SecurePeer host = new SecurePeer(REPEATS);
            SecurePeer member = new SecurePeer(REPEATS);
            int gen = start(host, member);
            int[] flags = {0x48, 0x08, 0x88, 0xC8};

            openPath(member);

            for (int i = 0; i < flags.length; i++) {
                byte[] part = createMovement(gen, i + 1, 0);
                part[39] = (byte) flags[i];
                // The last one's third tick has a button change.
                if (i == 3) {
                    part = Arrays.copyOf(part, 49);
                    part[48] = 0x08;
                }

                host.fallback(part);
                Assertions.assertEquals((byte) flags[i], read(member).samples().getLast()[39]);
            }
        }

        @Test
        @DisplayName("In a large party a line has no room for samples that only save a tick")
        void testRoom() throws Exception {
            Session source = new SecurePeer(REPEATS).session;
            Session recipient = new SecurePeer(REPEATS).session;
            MovementLedger ledger = new MovementLedger();
            byte[] data = Arrays.copyOfRange(createMovement(1, 1, 0), 12, 48);

            // Only the first of four ticks.
            data[27] = 0x48;

            RelayFrame spare = new RelayFrame(source, data);

            ledger.begin(1, List.of(source, recipient));
            for (int i = 3; i <= RepeatConstants.SPARE_PLAYERS; i++) ledger.begin(1, List.of(new SecurePeer(5).session));
            Downlink downlink = ledger.getDownlink(recipient, recipient.getDatagrams().getSecure());

            Assertions.assertTrue(ledger.isPartDue(downlink, 0, spare, 0));

            ledger.begin(1, List.of(new SecurePeer(5).session));
            Assertions.assertFalse(ledger.isPartDue(downlink, 0, spare, 0));
        }

        @Test
        @DisplayName("Repeats end after half a second")
        void testAge() throws Exception {
            SecurePeer host = new SecurePeer(5);
            SecurePeer member = new SecurePeer(REPEATS);
            int gen = start(host, member);

            openPath(member);
            host.bind(1);

            for (int i = 1; i <= 4; i++) {
                sendPlain(host, createMovement(gen, i, member.id));
                now += 240_000_000L;
                int[] expected = i < 4 ? IntStream.rangeClosed(1, i).toArray() : new int[] {2, 3, 4};
                Assertions.assertArrayEquals(expected, read(member).sequences());
            }
        }

        @Test
        @DisplayName("Only the newest that fit into a datagram repeat")
        void testCaps() throws Exception {
            SecurePeer host = new SecurePeer(5);
            SecurePeer member = new SecurePeer(REPEATS);
            int gen = start(host, member);
            Bundle bundle = null;

            openPath(member);
            host.bind(1);

            for (int i = 1; i <= 40; i++) {
                sendPlain(host, createMovement(gen, i, member.id));
                bundle = read(member);
            }

            Assertions.assertArrayEquals(IntStream.rangeClosed(18, 40).toArray(), bundle.sequences());
        }

        @Test
        @DisplayName("Without a path the unconfirmed samples go once by TCP")
        void testFallback() throws Exception {
            SecurePeer host = new SecurePeer(5);
            SecurePeer member = new SecurePeer(REPEATS);
            int gen = start(host, member);

            openPath(member);
            host.bind(1);

            for (int i = 1; i <= 2; i++) {
                sendPlain(host, createMovement(gen, i, member.id));
                read(member);
            }

            // A move takes the proof away at once.
            now += 200_000_000L;
            member.address = new InetSocketAddress("127.0.0.1", 6001);
            member.bind(2);

            for (int i = 3; i <= 4; i++) sendPlain(host, createMovement(gen, i, member.id));
            for (int i = 1; i <= 4; i++) Assertions.assertArrayEquals(createMovement(gen, i, host.id), member.packet(Packets.RELAY_STATE));

            Assertions.assertNull(member.tcp.readOutbound());
            Assertions.assertNull(udp.readOutbound());
        }
    }

    @Nested
    @DisplayName("Event Tests")
    class EventTests {
        @Test
        @DisplayName("A shot's copy goes only to those who can tell it from the shot")
        void testRecipients() throws Exception {
            SecurePeer host = new SecurePeer(REPEATS);
            SecurePeer member = new SecurePeer(REPEATS);
            SecurePeer plain = new SecurePeer(5);
            SecurePeer legacy = new SecurePeer(0);
            int gen = start(host, member, plain, legacy);

            openPath(member);
            host.bind(1);
            send(host, createMovement(gen, 1, 0), createShot(gen, 2, 0));

            Bundle bundle = read(member);

            Assertions.assertArrayEquals(new int[] {1, 2}, bundle.sequences());
            Assertions.assertArrayEquals(createShot(gen, 2, host.id), bundle.samples().getLast());

            for (SecurePeer peer : List.of(plain, legacy)) {
                peer.packet(peer == plain ? Packets.RELAY_STATE : Packets.RELAY);
                Assertions.assertNull(peer.tcp.readOutbound());
            }
        }

        @Test
        @DisplayName("Copies past their rate are dropped, but never movement or the events themselves")
        void testRate() throws Exception {
            SecurePeer host = new SecurePeer(REPEATS);
            SecurePeer member = new SecurePeer(REPEATS);
            int gen = start(host, member);
            RelayStats stats = host.session.getRelay().getStats();

            openPath(member);
            host.bind(1);

            for (int i = 1; i <= 400; i++) sendPlain(host, createShot(gen, i, 0));

            // One moment is one datagram, however many events it has.
            Assertions.assertArrayEquals(new int[] {1}, read(member).sequences());
            Assertions.assertNull(udp.readOutbound());
            Assertions.assertTrue(stats.getDrops(DropReason.RATE) > 100);

            long dropped = stats.getDrops(DropReason.RATE);

            now += 33_000_000L;
            sendPlain(host, createMovement(gen, 401, 0));
            Assertions.assertEquals(401, Arrays.stream(read(member).sequences()).max().getAsInt());

            byte[] shot = Arrays.copyOfRange(createShot(gen, 402, 0), 12, 52);

            for (int i = 0; i < 300; i++) RelayController.relay(null, host.session, new InputBuffer(ByteBuffer.allocate(44).putInt(0).put(shot).flip()));
            for (int i = 0; i < 300; i++) member.packet(Packets.RELAY);

            Assertions.assertEquals(dropped, stats.getDrops(DropReason.RATE));
        }

        @Test
        @DisplayName("Without a path a copy is not sent, as the event is on TCP already")
        void testFallback() throws Exception {
            SecurePeer host = new SecurePeer(REPEATS);
            SecurePeer member = new SecurePeer(REPEATS);
            int gen = start(host, member);

            host.bind(1);
            send(host, createShot(gen, 1, 0), createMovement(gen, 2, 0));

            Assertions.assertArrayEquals(createMovement(gen, 2, host.id), member.packet(Packets.RELAY_STATE));
            Assertions.assertNull(member.tcp.readOutbound());
        }

        @Test
        @DisplayName("A hit claim goes from the shooter to a target that knows claims, and nobody else")
        void testClaims() throws Exception {
            SecurePeer host = new SecurePeer(REPEATS);
            SecurePeer member = new SecurePeer(REPEATS);
            SecurePeer plain = new SecurePeer(5);
            int gen = start(host, member, plain);
            RelayStats stats = host.session.getRelay().getStats();

            openPath(member);
            host.bind(1);
            send(host, createClaim(gen, 1, member.id, 1, 0));
            Assertions.assertArrayEquals(createClaim(gen, 1, host.id, 1, 0), read(member).samples().getFirst());

            // To everyone, a wrong target, a wrong shooter, an older game.
            send(host, createClaim(gen, 2, 0, 1, 0));
            send(host, createClaim(gen, 3, member.id, 2, 0));
            send(host, createClaim(gen, 4, member.id, 1, 2));
            send(host, createClaim(gen, 5, plain.id, 2, 0));
            Assertions.assertEquals(4, stats.getDrops(DropReason.INVALID));
            Assertions.assertNull(plain.tcp.readOutbound());
        }

        @Test
        @DisplayName("Copies follow the rules of the events, and other events have none")
        void testRules() throws Exception {
            SecurePeer host = new SecurePeer(REPEATS);
            SecurePeer member = new SecurePeer(REPEATS);
            SecurePeer plain = new SecurePeer(5);
            int gen = start(host, member, plain);
            byte[] kill = createShot(gen, 2, 0);

            kill[15] = 4;
            member.bind(1);
            // The shot names the host's player.
            send(member, createShot(gen, 1, host.id), kill);
            Assertions.assertNull(host.tcp.readOutbound());
            Assertions.assertEquals(2, member.session.getRelay().getStats().getDrops(DropReason.INVALID));

            plain.bind(1);
            sendPlain(plain, createShot(gen, 1, host.id));
            Assertions.assertNull(host.tcp.readOutbound());
        }
    }

    @Nested
    @DisplayName("Generation Tests")
    class GenerationTests {
        @Test
        @DisplayName("A join loses nothing that was on its way, except for older games")
        void testChange() throws Exception {
            SecurePeer host = new SecurePeer(REPEATS);
            SecurePeer member = new SecurePeer(REPEATS);
            SecurePeer legacy = new SecurePeer(0);
            int gen = start(host, member, legacy);
            byte[][] samples = createSamples(gen, 1, 2, 0);

            member.bind(1);
            send(member, samples[0]);
            host.packet(Packets.RELAY_STATE);
            legacy.packet(Packets.RELAY);

            host.session.getParty().changeHost(member.session);

            int next = ByteBuffer.wrap(host.packet(Packets.STATE_GENERATION)).getInt();

            send(member, samples);
            Assertions.assertArrayEquals(createMovement(gen, 2, member.id), host.packet(Packets.RELAY_STATE));
            Assertions.assertNull(legacy.tcp.readOutbound());

            // The first sample of the new generation retires the old one.
            send(member, samples[1], createMovement(next, 1, 0));
            Assertions.assertArrayEquals(createMovement(next, 1, member.id), host.packet(Packets.RELAY_STATE));
            legacy.packet(Packets.RELAY);
            send(member, createMovement(gen, 3, 0));
            Assertions.assertNull(host.tcp.readOutbound());
            Assertions.assertEquals(0, member.session.getRelay().getStats().take().getDropped());
        }

        @Test
        @DisplayName("A bundle may span two generations on the way down")
        void testDownlink() throws Exception {
            SecurePeer host = new SecurePeer(REPEATS);
            SecurePeer member = new SecurePeer(REPEATS);
            int gen = start(host, member);

            openPath(member);
            host.fallback(createMovement(gen, 7, member.id));
            read(member);
            host.session.getParty().changeHost(member.session);

            int next = ByteBuffer.wrap(member.packet(Packets.STATE_GENERATION)).getInt();

            host.fallback(createMovement(next, 1, member.id));

            Bundle bundle = read(member);

            Assertions.assertArrayEquals(createMovement(gen, 7, host.id), bundle.samples().getFirst());
            Assertions.assertArrayEquals(createMovement(next, 1, host.id), bundle.samples().getLast());
        }

        @Test
        @DisplayName("The end of a match and a leaver take their samples with them")
        void testEnd() throws Exception {
            SecurePeer host = new SecurePeer(5);
            SecurePeer member = new SecurePeer(REPEATS);
            SecurePeer other = new SecurePeer(5);
            int gen = start(host, member, other);
            Party party = host.session.getParty();

            openPath(member);
            other.fallback(createMovement(gen, 1, member.id));
            read(member);
            party.remove(other.session, Participation.LEFT);

            int next = ByteBuffer.wrap(member.packet(Packets.STATE_GENERATION)).getInt();

            host.fallback(createMovement(next, 1, member.id));
            Assertions.assertArrayEquals(new int[] {1}, read(member).sequences());

            party.setState(MatchState.STAGING, false);
            party.setState(MatchState.STARTED, false);
            host.packet(Packets.STATE_GENERATION);
            host.packet(Packets.STATE_GENERATION);
            host.packet(Packets.STATE_GENERATION);
            send(member, createMovement(next, 1, host.id), createMovement(next, 2, host.id));
            Assertions.assertNull(host.tcp.readOutbound());
            Assertions.assertEquals(1, member.session.getRelay().getStats().getDrops(DropReason.STALE));
        }
    }

    /**
     * Sends samples as a client that repeats, confirming nothing.
     * @param peer The sending peer.
     * @param samples Its samples, oldest first.
     * @throws Exception When encryption fails.
     */

    private void send(SecurePeer peer, byte[]... samples) throws Exception {
        peer.send(peer.seal(2, ++sealed, createBundle(new int[0], samples)));
    }

    /**
     * Sends one sample as an older client does.
     * @param peer The sending peer.
     * @param sample The sample.
     * @throws Exception When encryption fails.
     */

    private void sendPlain(SecurePeer peer, byte[] sample) throws Exception {
        peer.send(peer.seal(2, ++sealed, sample));
    }

    /**
     * Confirms movement with a sample the rules refuse, which nobody else sees.
     * @param peer The confirming peer.
     * @param source Whose movement it got.
     * @param generation The last sample's generation.
     * @param sequence The last sample's sequence.
     * @throws Exception When encryption fails.
     */

    private void confirm(SecurePeer peer, SecurePeer source, int generation, int sequence) throws Exception {
        peer.send(peer.seal(2, ++sealed, createBundle(new int[] {source.id, generation, sequence}, createMovement(generation, 1, peer.id))));
    }

    /**
     * @param generation The movement generation.
     * @param first The first sequence.
     * @param last The last sequence.
     * @param target The recipient's session id, or zero for all.
     * @return One sample per sequence.
     */

    private static byte[][] createSamples(int generation, int first, int last, int target) {
        return IntStream.rangeClosed(first, last).mapToObj(sequence -> createMovement(generation, sequence, target)).toArray(byte[][]::new);
    }

    /**
     * @param generation The movement generation.
     * @param sequence The sequence.
     * @param peer The session id in the envelope.
     * @return A copy of a shot of the player in slot 0.
     */

    private static byte[] createShot(int generation, int sequence, int peer) {
        return ByteBuffer.allocate(52).putInt(generation).putInt(sequence).putInt(peer)
                .put((byte) 10).put((byte) 0x50).put((byte) 2).put((byte) 14).array();
    }

    /**
     * @param generation The movement generation.
     * @param sequence The sequence.
     * @param peer The session id in the envelope.
     * @param target The slot that was hit.
     * @param shooter The slot that claims it.
     * @return A copy of a hit claim.
     */

    private static byte[] createClaim(int generation, int sequence, int peer, int target, int shooter) {
        return ByteBuffer.allocate(68).putInt(generation).putInt(sequence).putInt(peer)
                .put((byte) 10).put((byte) 0x50).put((byte) 2).put((byte) 13).put((byte) target).put((byte) shooter).array();
    }

    /**
     * Writes a bundle byte by byte, independently of the server's own writer.
     * @param acks The acks, three numbers each.
     * @param samples The samples, oldest first.
     * @return The bundle.
     */

    private static byte[] createBundle(int[] acks, byte[]... samples) {
        ByteBuffer buffer = ByteBuffer.allocate(5 + acks.length * 4 + Arrays.stream(samples).mapToInt(sample -> 2 + sample.length).sum());

        buffer.putInt(0).put((byte) (acks.length / 3));
        for (int value : acks) buffer.putInt(value);
        for (byte[] sample : samples) buffer.putShort((short) sample.length).put(sample);

        return buffer.array();
    }

    /**
     * Reads the next datagram a peer got as a bundle.
     * @param peer The peer.
     * @return The bundle.
     * @throws Exception When decryption fails.
     */

    private static Bundle read(SecurePeer peer) throws Exception {
        byte[] body = peer.read(2);
        ByteBuffer buffer = ByteBuffer.wrap(body);

        Assertions.assertEquals(0, buffer.getInt());

        int[] ack = new int[buffer.get() * 3];

        for (int i = 0; i < ack.length; i++) ack[i] = buffer.getInt();

        List<byte[]> samples = new ArrayList<>();

        while (buffer.hasRemaining()) {
            byte[] sample = new byte[buffer.getShort()];
            buffer.get(sample);
            samples.add(sample);
        }

        return new Bundle(body.length, ack, samples);
    }

    /**
     * A session that lets another thread try to overtake it, once a sample is taken and before it is
     * relayed. That is the first time the relay asks for its counters.
     */

    private static final class OvertakenSession extends Session {
        private Thread rival; // Null once it has started.

        /**
         * @param channel The session's connection.
         */

        private OvertakenSession(Channel channel) {
            super(channel, "test", false, true, true);
        }

        /**
         * Lets the rival run until it waits or is done.
         * @return The session's end of the relay.
         */

        @Override
        public SessionRelay getRelay() {
            Thread next = rival;

            rival = null;

            // Only one sample is overtaken.
            if (next != null) {
                next.start();
                while (next.getState() != Thread.State.BLOCKED && next.getState() != Thread.State.TERMINATED) Thread.onSpinWait();
            }

            return super.getRelay();
        }
    }

    /**
     * What a client reads from a bundle.
     * @param length The body's length.
     * @param ack The numbers of its acks.
     * @param samples The samples, oldest first.
     */

    private record Bundle(int length, int[] ack, List<byte[]> samples) {
        /**
         * @return The samples' sequences.
         */

        int[] sequences() {
            return samples.stream().mapToInt(sample -> ByteBuffer.wrap(sample).getInt(4)).toArray();
        }
    }
}
