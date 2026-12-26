package com.openrac.server.game.party;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.SecureTestCase;
import com.openrac.server.controllers.RelayController;
import com.openrac.server.game.relay.CompactBundle;
import com.openrac.server.game.relay.Downlink;
import com.openrac.server.game.relay.StateBundle;
import com.openrac.server.game.session.SessionMetrics.Counter;
import com.openrac.server.system.constants.RepeatConstants;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Checks when a player gets the movement of the others, and how many datagrams that takes.
 */

@DisplayName("Movement Relay Tests")
class MovementRelayTests extends SecureTestCase {
    private static final int REPEATS = 5 | CapabilityConstants.EXT_STATE_REPEAT;
    private static final int COMPACT = REPEATS | CapabilityConstants.EXT_STATE_COMPACT;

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
        relay(peers.getFirst(), createMovement(gen, 1, member.id));
        Assertions.assertEquals(List.of(peers.getFirst().id), getSources(member));

        for (int i = 0; i < 5; i++) relay(peers.get(i), createMovement(gen, 2, member.id));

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

    /**
     * A queued update can outlive the connection that requested it.
     */

    @Nested
    @DisplayName("Pending datagrams")
    class PendingTests {
        @Test
        @DisplayName("An ack before the first send cannot cancel a pending datagram")
        void testEarlyAck() throws Exception {
            List<SecurePeer> peers = createPeers(10);
            SecurePeer member = peers.getLast();
            SecurePeer source = peers.getFirst();
            int generation = start(source, peers.subList(1, peers.size()).toArray(SecurePeer[]::new));
            MovementRelay movement = member.session.getParty().getRelay().getMovement();

            openPath(member);
            relay(source, createMovement(generation, 1, member.id));
            Assertions.assertEquals(List.of(source.id), getSources(member));

            // Both samples wait for the same scheduled send.
            relay(peers.get(1), createMovement(generation, 1, member.id));
            relay(peers.get(2), createMovement(generation, 1, member.id));
            Assertions.assertNull(udp.readOutbound());
            movement.confirm(member.session, member.session.getDatagrams().getSecure(), List.of(new StateBundle.Ack(peers.get(1).id, generation, 1)), now);
            advance();

            Assertions.assertEquals(List.of(peers.get(1).id, peers.get(2).id), getSources(member));
        }

        @Test
        @DisplayName("Replacing the link discards a pending datagram for its old endpoint")
        void testReplacedLink() throws Exception {
            List<SecurePeer> peers = createPeers(10);
            SecurePeer member = peers.getLast();
            SecurePeer host = peers.getFirst();
            int generation = start(host, peers.subList(1, peers.size()).toArray(SecurePeer[]::new));

            openPath(member);
            relay(host, createMovement(generation, 1, member.id));
            Assertions.assertEquals(List.of(host.id), getSources(member));
            relay(host, createMovement(generation, 2, member.id));
            Assertions.assertNull(udp.readOutbound());

            member.session.getDatagrams().setSecure(null);
            advance();
            Assertions.assertNull(udp.readOutbound());
        }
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
        relay(peers.getFirst(), createMovement(gen, 1, member.id));
        getSources(member);

        for (int i = 0; i < 23; i++) relay(peers.get(i), createMovement(gen, 2, member.id));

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
        relay(peers.getFirst(), createMovement(gen, 1, member.id));
        getSources(member);
        relay(peers.get(1), createMovement(gen, 1, member.id));
        relay(peers.get(2), createMovement(gen, 1, member.id));
        member.session.getParty().remove(peers.get(1).session, Participation.LEFT);
        advance();
        Assertions.assertEquals(List.of(peers.get(2).id), getSources(member));
    }

    @Test
    @DisplayName("A compact bundle cannot recreate a queue after the sender leaves")
    void testLateBundle() {
        SecurePeer host = new SecurePeer(COMPACT);
        SecurePeer member = new SecurePeer(COMPACT);
        int generation = start(host, member);
        Party party = member.session.getParty();
        MovementRelay movement = party.getRelay().getMovement();
        CompactBundle bundle = CompactBundle.read(compact(generation, -1, 0, new int[0], createShort(0, generation, 1, 0)));

        Assertions.assertNotNull(movement.expand(member.session, member.session.getDatagrams().getSecure(), bundle, now));
        party.remove(member.session, Participation.LEFT);
        Assertions.assertNull(movement.expand(member.session, member.session.getDatagrams().getSecure(), bundle, now));
    }

    @Test
    @DisplayName("The short form carries the same movement, and names players by their seats")
    void testCompact() throws Exception {
        SecurePeer host = new SecurePeer(COMPACT);
        SecurePeer member = new SecurePeer(COMPACT);
        int gen = start(host, member);

        openPath(member);
        openPath(host);
        // A client's own sample, for everybody.
        host.send(host.seal(2, ++sealed, compact(gen, -1, 0, new int[0], createShort(0xFF, gen, 1, 0))));

        ByteBuffer body = ByteBuffer.wrap(member.read(2));

        Assertions.assertEquals(0, body.getInt());
        // Nothing of its own was handled yet.
        Assertions.assertEquals(0x82000000, body.getInt());
        Assertions.assertEquals(0, body.get());
        Assertions.assertEquals(38, body.getShort());
        Assertions.assertArrayEquals(createShort(0, gen, 1, 0), rest(body));

        // Its answer confirms that one, so only the next one comes.
        member.send(member.seal(2, ++sealed, compact(gen, -1, 1, new int[] {1}, createShort(0, gen, 1, 0))));
        Assertions.assertArrayEquals(createShort(1, gen, 1, 0), Arrays.copyOfRange(host.read(2), 11, 11 + 38));
        host.send(host.seal(2, ++sealed, compact(gen, -1, 0, new int[0], createShort(0xFF, gen, 2, 0))));
        body = ByteBuffer.wrap(member.read(2));
        Assertions.assertEquals(9 + 2 + 38, body.capacity());
        Assertions.assertEquals((byte) gen, body.get(5));
        Assertions.assertEquals(1, body.get(6));
        Assertions.assertEquals(1, body.getShort(7));
    }

    @Test
    @DisplayName("Parts come only of players who are wanted, except the ones with a place")
    void testWanted() throws Exception {
        List<SecurePeer> peers = Stream.generate(() -> new SecurePeer(COMPACT)).limit(3).toList();
        SecurePeer host = peers.getFirst();
        SecurePeer member = peers.getLast();
        int gen = start(host, peers.get(1), member);

        openPath(member);
        // It wants seat 1 and not seat 0.
        now = System.nanoTime();
        member.send(member.seal(2, ++sealed, compact(gen, 2, 0, new int[0], createShort(1, gen, 1, 0))));

        host.fallback(createPart(gen, 1, member.id, 0x08));
        Assertions.assertNull(udp.readOutbound());
        peers.get(1).fallback(createPart(gen, 2, member.id, 0x08));
        Assertions.assertNotNull(member.read(2));

        // The whole packet goes to everybody.
        host.fallback(createPart(gen, 2, member.id, 0));
        Assertions.assertNotNull(member.read(2));

        byte[] place = Arrays.copyOf(createPart(gen, 3, member.id, 0x09), 48 + 17);
        host.fallback(place);
        Assertions.assertNotNull(member.read(2));
    }

    @Test
    @DisplayName("A list of wanted players counts for a second, then everybody is wanted")
    void testStaleList() {
        SecurePeer member = new SecurePeer(COMPACT);
        Downlink downlink = new Downlink(member.session, member.session.getDatagrams().getSecure());

        Assertions.assertTrue(downlink.isWanted(23, now));
        downlink.setWanted(1, now);
        Assertions.assertTrue(downlink.isWanted(0, now));
        Assertions.assertFalse(downlink.isWanted(23, now + RepeatConstants.WANTED_NANOS - 1));
        Assertions.assertTrue(downlink.isWanted(23, now + RepeatConstants.WANTED_NANOS));
    }

    @Test
    @DisplayName("A sample for an empty seat reaches nobody")
    void testEmptySeat() throws Exception {
        SecurePeer host = new SecurePeer(COMPACT);
        SecurePeer member = new SecurePeer(COMPACT);
        int gen = start(host, member);

        openPath(member);
        openPath(host);
        host.send(host.seal(2, ++sealed, compact(gen, -1, 0, new int[0], createShort(7, gen, 1, 0))));
        Assertions.assertNull(udp.readOutbound());
        Assertions.assertNull(member.tcp.readOutbound());
    }

    /**
     * Keeps arrivals within one flush interval even on a busy test machine.
     * @param peer The sender.
     * @param body Its stamped sample.
     */

    private void relay(SecurePeer peer, byte[] body) {
        RelayController.relayState(null, peer.session, peer.session.getDatagrams().getSecure(), new InputBuffer(body), now);
    }

    /**
     * Writes a client's short bundle by the text of the protocol alone.
     * @param generation The generation of the acks.
     * @param wanted The wanted seats.
     * @param acked The seats with an ack.
     * @param acks Their sequences.
     * @param sample The one sample.
     * @return The body.
     */

    private static byte[] compact(int generation, int wanted, int acked, int[] acks, byte[] sample) {
        ByteBuffer body = ByteBuffer.allocate(14 + 2 * acks.length + 2 + sample.length).putInt(0).put((byte) 0x81).put((byte) generation).putInt(wanted).putInt(acked);

        for (int ack : acks) body.putShort((short) ack);

        return body.putShort((short) sample.length).put(sample).array();
    }

    /**
     * @param seat The seat it is for or from.
     * @param generation Its generation.
     * @param sequence Its sequence.
     * @param flags The movement's flags.
     * @return A short sample of movement without buttons.
     */

    private static byte[] createShort(int seat, int generation, int sequence, int flags) {
        return ByteBuffer.allocate(38).put((byte) seat).put((byte) generation).putShort((short) sequence).put((byte) 0x80).put((byte) 9).put(6 + 0x17, (byte) flags).array();
    }

    /**
     * @param generation Its generation.
     * @param sequence Its sequence.
     * @param target Whom it is for.
     * @param flags The movement's flags.
     * @return The same in the longer form.
     */

    private static byte[] createPart(int generation, int sequence, int target, int flags) {
        byte[] sample = createMovement(generation, sequence, target);

        sample[39] = (byte) flags;

        return sample;
    }

    /**
     * @param body A body.
     * @return What was not read of it.
     */

    private static byte[] rest(ByteBuffer body) {
        return Arrays.copyOfRange(body.array(), body.position(), body.limit());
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
