package com.openrac.server.game.party;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.values.Participation;
import com.openrac.server.game.relay.DropReason;

import java.nio.ByteBuffer;

/**
 * A new roster or match starts the numbers over, and nothing of the old one counts.
 */

@DisplayName("Movement Generation Tests")
class MovementGenerationTests extends MovementTestCase {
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
