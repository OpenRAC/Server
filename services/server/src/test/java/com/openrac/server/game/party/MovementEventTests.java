package com.openrac.server.game.party;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.server.controllers.RelayController;
import com.openrac.server.game.relay.DropReason;
import com.openrac.server.game.relay.RelayStats;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;

/**
 * Copies of events beside the movement: who gets them, how many and which the rules refuse.
 */

@DisplayName("Movement Event Tests")
class MovementEventTests extends MovementTestCase {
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
