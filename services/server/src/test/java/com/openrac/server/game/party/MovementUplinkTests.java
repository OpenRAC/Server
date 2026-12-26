package com.openrac.server.game.party;

import io.netty.channel.Channel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Packets;
import com.openrac.server.game.relay.DropReason;
import com.openrac.server.game.relay.RelayStats;
import com.openrac.server.game.relay.SessionRelay;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.RelayConstants;

import java.util.Arrays;
import java.util.List;

/**
 * What a client repeats: each sample is taken once and in order, by whatever way it comes.
 */

@DisplayName("Movement Uplink Tests")
class MovementUplinkTests extends MovementTestCase {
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
}
