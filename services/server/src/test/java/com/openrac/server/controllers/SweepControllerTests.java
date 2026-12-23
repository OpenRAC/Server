package com.openrac.server.controllers;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.out.TimePacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.utils.Clock;
import com.openrac.server.Client;
import com.openrac.server.ClientTestCase;
import com.openrac.server.PartyRequests;
import com.openrac.server.game.party.PartyPolicy;
import com.openrac.server.game.session.Session;
import com.openrac.server.system.constants.SessionConstants;

import java.util.List;

/**
 * Checks what the sweep does with clients gone quiet, loading or dropped too long ago.
 */

@DisplayName("Sweep Controller Tests")
class SweepControllerTests extends ClientTestCase {
    @Nested
    @DisplayName("Keep Alive Tests")
    class KeepAliveTests {
        @Test
        @DisplayName("A keep-alive member gone quiet is dropped and the others hear it left")
        void testQuietMember() {
            Client host = connect("Ratchet");
            Client member = connect("Clank", CapabilityConstants.CLIENT_KEEPS_ALIVE);

            gather(host, member);
            SweepController.sweep(getIdleLimit());

            Assertions.assertFalse(member.channel.isActive());
            Assertions.assertEquals(member.id, host.receiveParty(Opcodes.Party.LEFT).readInt());
        }

        @Test
        @DisplayName("A keep-alive host gone quiet leaves as a host does, ending a party nobody takes over")
        void testQuietHost() {
            Client host = connect("Ratchet", CapabilityConstants.CLIENT_KEEPS_ALIVE);
            Client member = connect("Clank");

            gather(host, member);
            SweepController.sweep(getIdleLimit());

            Assertions.assertFalse(host.channel.isActive());
            member.receiveParty(Opcodes.Party.END);
        }

        @Test
        @DisplayName("A keep-alive member heard within the limit stays")
        void testHeardMember() {
            Client host = connect("Ratchet");
            Client member = connect("Clank", CapabilityConstants.CLIENT_KEEPS_ALIVE);

            gather(host, member);
            SweepController.sweep(Clock.now() + SessionConstants.KEEP_ALIVE_IDLE_SECONDS * 1000L - 2000L);

            Assertions.assertTrue(member.channel.isActive());
            host.assertSilent();
        }

        @Test
        @DisplayName("A member that never promised TIME is never dropped for silence")
        void testNoPromise() {
            Client host = connect("Ratchet");
            Client member = connect("Clank");

            gather(host, member);
            SweepController.sweep(getIdleLimit());

            Assertions.assertTrue(member.channel.isActive());
            host.assertSilent();
        }
    }

    @Nested
    @DisplayName("Modern Client Tests")
    class ModernTests {
        @Test
        @DisplayName("A keep-alive host gone quiet is replaced, not the party ended")
        void testQuietHost() {
            Client[] party = connectTrio();

            // The members are loading, so only the host is silent too long.
            party[1].send(PartyRequests.loading(90));
            party[2].send(PartyRequests.loading(90));
            SweepController.sweep(Clock.now() + SessionConstants.KEEP_ALIVE_IDLE_SECONDS * 1000L + 1000L);

            Assertions.assertFalse(party[0].channel.isActive());

            for (Client member : List.of(party[1], party[2])) {
                assertHost(member, party[1].id);
                Assertions.assertEquals(party[0].id, member.receiveParty(Opcodes.Party.LEFT).readInt());
                member.receiveParty(Opcodes.Party.SLOTS);
                member.assertSilent();
            }
        }

        @Test
        @DisplayName("A member loading a map stays past the idle limit, until its load runs out")
        void testLoading() {
            Client[] party = connectTrio();
            long now = Clock.now();

            party[1].send(PartyRequests.loading(60));
            party[0].send(new TimePacket(0L));
            party[2].send(new TimePacket(0L));
            party[0].receive(Packets.TIME);
            party[2].receive(Packets.TIME);

            // Inside its load the loader stays, however long it is silent.
            SweepController.sweep(now + SessionConstants.KEEP_ALIVE_IDLE_SECONDS * 1000L - 1000L);
            Assertions.assertTrue(party[1].channel.isActive());

            SweepController.sweep(now + 45_000L);
            Assertions.assertTrue(party[1].channel.isActive());

            SweepController.sweep(now + 61_000L + SessionConstants.KEEP_ALIVE_IDLE_SECONDS * 1000L);
            Assertions.assertFalse(party[1].channel.isActive());
        }

        @Test
        @DisplayName("A client gone quiet is taken for dropped, and an old client still just leaves")
        void testQuietAndOld() {
            Client host = connectResuming("Ratchet");
            String code = host.create();
            Client member = connectResuming("Clank");
            Client old = connect("Qwark");
            member.join(code, 2);
            host.receiveParty(Opcodes.Party.JOINED);
            old.join(code, 3);
            host.receiveParty(Opcodes.Party.JOINED);
            member.receiveParty(Opcodes.Party.JOINED);

            // An old client that goes is gone, at once.
            old.channel.close();
            Assertions.assertEquals(old.id, host.receiveParty(Opcodes.Party.LEFT).readInt());
            Assertions.assertEquals(old.id, member.receiveParty(Opcodes.Party.LEFT).readInt());

            // A member silent for the idle time is closed; its slot waits.
            SweepController.sweep(Clock.now() + SessionConstants.PARTY_IDLE_SECONDS * 1000L + 1000L);
            Assertions.assertFalse(member.channel.isActive());
        }

        @Test
        @DisplayName("A party whose members all dropped is kept for two minutes")
        void testEmptyParty() {
            EmbeddedChannel channel = new EmbeddedChannel();
            Session host = new Session(channel, "user", true, false, true);

            host.getClient().describe(1, "", DiscRegion.PAL, 8);
            host.getClient().enableChat(false);
            host.getClient().setExtensions(CapabilityConstants.EXT_FILTERS);
            ReservationController.open(host, "", FAMILY, 1, 4, PartyPolicy.open);

            String code = host.getParty().getCode();
            long now = Clock.now();

            ResumeController.suspend(host, now);
            SweepController.sweep(now + 119_999);
            Assertions.assertTrue(PartyController.exists(code));
            SweepController.sweep(now + 120_000);
            Assertions.assertFalse(PartyController.exists(code));
            channel.finishAndReleaseAll();
        }
    }

    /**
     * @return The sweep time just past the keep-alive idle limit.
     */

    private static long getIdleLimit() {
        return Clock.now() + SessionConstants.KEEP_ALIVE_IDLE_SECONDS * 1000L + 1000L;
    }
}
