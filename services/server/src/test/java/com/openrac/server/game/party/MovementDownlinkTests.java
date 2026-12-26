package com.openrac.server.game.party;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.server.game.relay.Downlink;
import com.openrac.server.game.relay.RelayFrame;
import com.openrac.server.game.session.Session;
import com.openrac.server.net.datagrams.SecureLink;
import com.openrac.server.system.constants.RepeatConstants;

import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

/**
 * What the server repeats: movement lost on the way comes back with the next datagram until the
 * recipient confirms it.
 */

@DisplayName("Movement Downlink Tests")
class MovementDownlinkTests extends MovementTestCase {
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
        Assertions.assertTrue(link.send(Opcodes.Datagram.STATE, () -> new byte[16], now));

        // The bind is stale by now.
        now += 1_000_000_000L;
        Assertions.assertFalse(link.send(Opcodes.Datagram.STATE, () -> new byte[16], now));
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
