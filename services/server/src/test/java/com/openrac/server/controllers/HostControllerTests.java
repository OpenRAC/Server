package com.openrac.server.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.out.DataPacket;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.utils.Clock;
import com.openrac.server.Client;
import com.openrac.server.ClientTestCase;
import com.openrac.server.PartyRequests;
import com.openrac.server.system.constants.PartyConstants;

import java.util.List;

/**
 * Checks who hosts a party after its host left, dropped or declined, and what only a host may say.
 */

@DisplayName("Host Controller Tests")
class HostControllerTests extends ClientTestCase {
    private String code; // The code of the party connectSuccession() made.

    @Nested
    @DisplayName("Leave Tests")
    class LeaveTests {
        @Test
        @DisplayName("A host that leaves naming nobody is followed by the lowest slot, then the others hear it left")
        void testLeave() {
            Client[] party = connectTrio();

            party[0].send(new PartyPacket(Opcodes.Party.LEAVE));

            for (Client member : List.of(party[1], party[2])) {
                assertHost(member, party[1].id);
                Assertions.assertEquals(party[0].id, member.receiveParty(Opcodes.Party.LEFT).readInt());
                member.receiveParty(Opcodes.Party.SLOTS);
            }

            // The party goes on, and its new host has the say.
            party[1].send(PartyRequests.state(MatchState.STARTED, 0));
            party[1].assertSilent();
        }

        @Test
        @DisplayName("A host that names its successors is followed by its first choice")
        void testSuccessors() {
            Client[] party = connectTrio();

            party[0].send(PartyRequests.successors(false, party[2].id));
            party[0].channel.close();

            assertHost(party[1], party[2].id);
            assertHost(party[2], party[2].id);
        }

        @Test
        @DisplayName("A new host that cannot declines, and the next one hosts")
        void testDecline() {
            Client[] party = connectSuccession();

            party[0].send(new PartyPacket(Opcodes.Party.LEAVE));
            assertHost(party[1], party[2].id, 1);
            assertHost(party[2], party[2].id, 1);

            // Then the old host is gone from everyone's list.
            Assertions.assertEquals(party[0].id, party[1].receiveParty(Opcodes.Party.LEFT).readInt());
            Assertions.assertEquals(party[0].id, party[2].receiveParty(Opcodes.Party.LEFT).readInt());

            party[2].send(PartyRequests.successors(true));
            assertHost(party[1], party[1].id, 2);
            assertHost(party[2], party[1].id, 2);

            // With no one left, the party is over.
            party[1].send(PartyRequests.successors(true));
            party[1].receiveParty(Opcodes.Party.END);
            party[2].receiveParty(Opcodes.Party.END);
        }

        @Test
        @DisplayName("A host that named nobody ends the party, as ever")
        void testNoSuccessors() {
            Client host = connectResuming("Ratchet");
            String code = host.create();
            Client member = connectResuming("Clank");

            member.join(code, 2);
            host.receiveParty(Opcodes.Party.JOINED);
            host.send(new PartyPacket(Opcodes.Party.LEAVE));
            member.receiveParty(Opcodes.Party.END);
        }

        @Test
        @DisplayName("Only the host says where its match stands")
        void testHostOnly() {
            Client host = connectModern("Ratchet");
            String code = createRoom(host);
            Client member = connectModern("Clank");

            joinRoom(member, code);
            readJoined(host);

            member.send(PartyRequests.state(MatchState.STARTED, 0));
            Assertions.assertEquals(Opcodes.Error.NOT_HOST, member.receiveError());
        }
    }

    @Nested
    @DisplayName("Drop Tests")
    class DropTests {
        @Test
        @DisplayName("Past the grace the host's first choice hosts, and data goes by the new host")
        void testTakeOver() {
            Client[] party = connectSuccession();
            long dropped = Clock.now();

            party[0].channel.close();
            assertNotice(party[1], party[0].id, false);
            assertNotice(party[2], party[0].id, false);

            // Those who waited keep talking.
            SweepController.sweep(dropped + PartyConstants.HOST_GRACE_SECONDS * 1000L - 1000L);
            party[1].assertSilent();

            SweepController.sweep(dropped + PartyConstants.HOST_GRACE_SECONDS * 1000L + 1000L);
            assertHost(party[1], party[2].id, 1);
            assertHost(party[2], party[2].id, 1);

            // The other member and the new host now reach each other.
            party[1].send(new DataPacket(0, new byte[] {7}));
            Assertions.assertEquals(party[1].id, party[2].receive(Packets.DATA).readInt());
            party[2].send(new DataPacket(0, new byte[] {8}));
            Assertions.assertEquals(party[2].id, party[1].receive(Packets.DATA).readInt());
        }

        @Test
        @DisplayName("Back within the grace, the host is the host, and nothing changes hands")
        void testHostBackInTime() {
            Client[] party = connectSuccession();
            long dropped = Clock.now();

            party[1].send(PartyRequests.successors(false, party[1].id));
            // A member has no say.
            Assertions.assertEquals(Opcodes.Error.NOT_HOST, party[1].receiveError());

            party[0].channel.close();
            assertNotice(party[1], party[0].id, false);
            assertNotice(party[2], party[0].id, false);

            // Nobody finds its way in meanwhile.
            Client stranger = connect("Nefarious");

            stranger.send(new PartyPacket(Opcodes.Party.JOIN, code));
            Assertions.assertEquals(Opcodes.Error.PARTY_NOT_FOUND, stranger.receiveError());

            Client back = connectResuming("Ratchet");

            back.send(PartyRequests.resume(code, party[0].id, party[0].resumeToken));
            back.readGreeting();
            back.receiveParty(Opcodes.Party.INFO);
            assertNotice(party[1], party[0].id, true);
            assertNotice(party[2], party[0].id, true);

            /* The grace it left runs out for nobody. (That far ahead it looks quiet, and is closed: a new
               drop, with a grace of its own.) */
            SweepController.sweep(dropped + PartyConstants.HOST_GRACE_SECONDS * 1000L + 1000L);
            assertNotice(party[1], party[0].id, false);
            assertNotice(party[2], party[0].id, false);
            party[1].assertSilent();
            party[2].assertSilent();
        }

        @Test
        @DisplayName("An old host that comes back finds a member's place, and who hosts")
        void testOldHostBack() {
            Client host = connectResuming("Ratchet");
            String code = host.create();
            Client member = connect("Clank");

            member.join(code, 2);
            host.receiveParty(Opcodes.Party.JOINED);
            host.send(PartyRequests.successors(false, member.id));

            long dropped = Clock.now();
            int id = host.id;
            long token = host.resumeToken;

            host.channel.close();
            assertNotice(member, id, false);
            SweepController.sweep(dropped + PartyConstants.HOST_GRACE_SECONDS * 1000L + 1000L);
            assertHost(member, member.id, 1);

            Client back = connectResuming("Ratchet");

            back.send(PartyRequests.resume(code, id, token));
            back.readGreeting();

            InputBuffer info = back.receiveParty(Opcodes.Party.INFO);

            Assertions.assertEquals(code, info.readString());
            Assertions.assertEquals(member.id, info.readInt());

            int count = info.readUnsignedByte();

            for (int i = 0; i < count; i++) {
                info.readInt();
                info.readString();
            }

            info.readString();
            Assertions.assertEquals(1, info.readInt());
            assertNotice(member, id, true);

            // Its data is a member's now.
            back.send(new DataPacket(0, new byte[] {9}));
            Assertions.assertEquals(id, member.receive(Packets.DATA).readInt());
        }
    }

    /**
     * Checks who hosts now, and how often the host has changed.
     * @param client A member.
     * @param id The new host expected.
     * @param epoch The changes expected so far.
     */

    private static void assertHost(Client client, int id, int epoch) {
        Assertions.assertEquals(epoch, assertHost(client, id).readInt());
    }

    /**
     * Opens a party whose host named the last member, then the first, to follow it.
     * @return The host, then the members in slot order.
     */

    private Client[] connectSuccession() {
        Client host = connectResuming("Ratchet");
        Client first = connect("Clank");
        Client second = connect("Qwark");

        code = gather(host, first, second);
        host.send(PartyRequests.successors(false, second.id, first.id));

        return new Client[] {host, first, second};
    }
}
