package com.openrac.server.game.party;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.server.SecureTestCase;
import com.openrac.server.game.relay.StateBundle;
import com.openrac.server.game.session.SessionMetrics.Counter;
import com.openrac.server.system.constants.RepeatConstants;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Checks when a player gets the movement of the others, and how many datagrams that takes.
 */

@DisplayName("Movement Relay Tests")
class MovementRelayTests extends SecureTestCase {
    private static final int REPEATS = 5 | CapabilityConstants.EXT_STATE_REPEAT;

    /**
     * Stops the clock of the socket's own thread.
     */

    @BeforeEach
    void freeze() {
        udp.freezeTime();
    }

    @Test
    @DisplayName("In a larger party samples of several players share a datagram")
    void testJoined() throws Exception {
        List<SecurePeer> peers = createPeers(12);
        SecurePeer member = peers.getLast();
        int gen = start(peers.getFirst(), peers.subList(1, 12).toArray(SecurePeer[]::new));

        openPath(member);

        // Nothing went out lately, so the first one does not wait.
        peers.getFirst().fallback(createMovement(gen, 1, member.id));
        Assertions.assertEquals(List.of(peers.getFirst().id), getSources(member));

        for (int i = 0; i < 5; i++) peers.get(i).fallback(createMovement(gen, 2, member.id));

        Assertions.assertNull(udp.readOutbound());
        advance();
        Assertions.assertEquals(Stream.of(0, 0, 1, 2, 3, 4).map(i -> peers.get(i).id).toList(), getSources(member));
        Assertions.assertNull(udp.readOutbound());
        Assertions.assertEquals(2, member.session.getMetrics().getCount(Counter.DATAGRAMS));

        // The next one has waited long enough.
        advance();
        peers.get(1).fallback(createMovement(gen, 3, member.id));
        Assertions.assertEquals(List.of(peers.get(1).id, peers.get(1).id), getSources(member));
    }

    @Test
    @DisplayName("In a party of eight nobody waits")
    void testSmall() throws Exception {
        List<SecurePeer> peers = createPeers(8);
        SecurePeer member = peers.getLast();
        int gen = start(peers.getFirst(), peers.subList(1, 8).toArray(SecurePeer[]::new));

        openPath(member);

        for (int i = 0; i < 7; i++) {
            peers.get(i).fallback(createMovement(gen, 1, member.id));
            Assertions.assertEquals(List.of(peers.get(i).id), getSources(member));
        }
    }

    @Test
    @DisplayName("What does not fit into one datagram fills a second one, and no sample is torn")
    void testSplit() throws Exception {
        List<SecurePeer> peers = createPeers(24);
        SecurePeer member = peers.getLast();
        int gen = start(peers.getFirst(), peers.subList(1, 24).toArray(SecurePeer[]::new));

        openPath(member);
        peers.getFirst().fallback(createMovement(gen, 1, member.id));
        getSources(member);

        for (int i = 0; i < 23; i++) peers.get(i).fallback(createMovement(gen, 2, member.id));

        advance();

        List<Integer> first = getSources(member);
        List<Integer> second = getSources(member);

        Assertions.assertNull(udp.readOutbound());
        Assertions.assertEquals(24, first.size() + second.size());
        Assertions.assertEquals(23, Stream.concat(first.stream(), second.stream()).distinct().count());
    }

    @Test
    @DisplayName("Without a path everything goes over TCP at once")
    void testBlocked() {
        List<SecurePeer> peers = createPeers(10);
        SecurePeer member = peers.getLast();
        int gen = start(peers.getFirst(), peers.subList(1, 10).toArray(SecurePeer[]::new));

        for (int i = 0; i < 5; i++) {
            peers.get(i).fallback(createMovement(gen, 1, member.id));
            Assertions.assertArrayEquals(createMovement(gen, 1, peers.get(i).id), member.packet(Packets.RELAY_STATE));
        }
    }

    @Test
    @DisplayName("A player who leaves while samples wait takes his own along")
    void testLeaver() throws Exception {
        List<SecurePeer> peers = createPeers(10);
        SecurePeer member = peers.getLast();
        int gen = start(peers.getFirst(), peers.subList(1, 10).toArray(SecurePeer[]::new));

        openPath(member);
        peers.getFirst().fallback(createMovement(gen, 1, member.id));
        getSources(member);
        peers.get(1).fallback(createMovement(gen, 1, member.id));
        peers.get(2).fallback(createMovement(gen, 1, member.id));
        member.session.getParty().remove(peers.get(1).session, Participation.LEFT);
        advance();
        Assertions.assertEquals(List.of(peers.get(2).id), getSources(member));
    }

    /**
     * @param count How many.
     * @return Players whose games repeat movement.
     */

    private List<SecurePeer> createPeers(int count) {
        return Stream.generate(() -> new SecurePeer(REPEATS)).limit(count).toList();
    }

    /**
     * Lets the time pass that samples wait for each other.
     */

    private void advance() {
        udp.advanceTimeBy(RepeatConstants.JOIN_NANOS, TimeUnit.NANOSECONDS);
        udp.runScheduledPendingTasks();
        // The players' samples carry the real time.
        long until = System.nanoTime() + RepeatConstants.JOIN_NANOS;

        while (System.nanoTime() < until) Thread.onSpinWait();
    }

    /**
     * @param peer A player.
     * @return Whose samples the next datagram has, in its order.
     * @throws Exception When decryption fails.
     */

    private static List<Integer> getSources(SecurePeer peer) throws Exception {
        byte[] body = peer.read(2);

        Assertions.assertTrue(body.length <= 1162);

        return StateBundle.read(body).samples().stream().map(sample -> ByteBuffer.wrap(sample.body()).getInt(8)).toList();
    }
}
