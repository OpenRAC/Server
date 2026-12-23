package com.openrac.server.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.net.packets.out.RelayPacket;
import com.openrac.common.system.constants.RoomConstants;
import com.openrac.server.Client;
import com.openrac.server.ClientTestCase;
import com.openrac.server.Listing;
import com.openrac.server.PartyRequests;
import com.openrac.server.system.constants.PartyConstants;

import java.util.List;
import java.util.Map;

/**
 * Checks who gets into a party, by code or by match finding, and how a member goes again.
 */

@DisplayName("Membership Controller Tests")
class MembershipControllerTests extends ClientTestCase {
    @Nested
    @DisplayName("Join Tests")
    class JoinTests {
        @Test
        @DisplayName("Joining an unknown, full or second party is refused")
        void testJoinRefusals() {
            Client host = connect("Ratchet");
            String code = host.create();

            Client stranger = connect("Stranger");

            stranger.send(new PartyPacket(Opcodes.Party.JOIN, "NOPE00"));
            Assertions.assertEquals(Opcodes.Error.PARTY_NOT_FOUND, stranger.receiveError());

            host.send(new PartyPacket(Opcodes.Party.CREATE));
            Assertions.assertEquals(Opcodes.Error.ALREADY_IN_PARTY, host.receiveError());

            // Fill the party up to its limit.
            for (int i = 1; i < PartyConstants.MAX_PARTY_SIZE; i++) connect("Member" + i).join(code, i + 1);

            stranger.send(new PartyPacket(Opcodes.Party.JOIN, code));
            Assertions.assertEquals(Opcodes.Error.PARTY_FULL, stranger.receiveError());
        }

        @Test
        @DisplayName("A newcomer gets its members and slots first, the others its slot with its name")
        void testOrder() {
            Client host = connectModern("Ratchet");
            String code = createRoom(host);
            Client member = connectModern("Clank");

            member.send(PartyRequests.join(code, FAMILY));

            InputBuffer info = member.receiveParty(Opcodes.Party.INFO);

            info.readString();
            Assertions.assertEquals(host.id, info.readInt());
            Assertions.assertEquals(2, info.readUnsignedByte());

            Assertions.assertEquals(Map.of(host.id, 0, member.id, 1), readSlots(member));
            member.assertSilent();

            Assertions.assertArrayEquals(new int[] {member.id, 1}, readJoined(host));
            host.assertSilent();

            // Discard malformed frames without breaking the next directed replay.
            host.send(new RelayPacket(member.id, new byte[] {2, 1}));
            host.send(new RelayPacket(member.id, new byte[] {10}));
            member.assertSilent();
            host.send(new RelayPacket(member.id, new byte[] {8}));
            Assertions.assertEquals(1, member.receiveRelays().size());
        }

        @Test
        @DisplayName("A room counts game slots: a console with two players fills two")
        void testPlayers() {
            Client host = connectModern("Ratchet");
            String code = createRoom(host, 2, 4);
            Client pair = connectModern("Clank");
            Client third = connectModern("Qwark");

            joinRoom(pair, code, 2);
            readJoined(host);

            third.send(PartyRequests.join(code, FAMILY, 1));
            Assertions.assertEquals(Opcodes.Error.PARTY_FULL, third.receiveError());

            Client viewer = connectModern("Skrunch");
            PartyPacket list = new PartyPacket(Opcodes.Party.LIST, FAMILY);

            viewer.send(list);
            Assertions.assertEquals(0, viewer.receiveParty(Opcodes.Party.LIST).readUnsignedByte());
        }

        @Test
        @DisplayName("A started match takes nobody, is not listed or found, until the host lets it")
        void testStarted() {
            Client host = connectModern("Ratchet");
            String code = createRoom(host);
            Client late = connectModern("Clank");

            host.send(PartyRequests.state(MatchState.STARTED, 0));

            late.send(PartyRequests.join(code, FAMILY));
            Assertions.assertEquals(Opcodes.Error.MATCH_STARTED, late.receiveError());

            late.send(new PartyPacket(Opcodes.Party.LIST, FAMILY));
            Assertions.assertEquals(0, late.receiveParty(Opcodes.Party.LIST).readUnsignedByte());

            // Between rounds the host lets newcomers in.
            host.send(PartyRequests.state(MatchState.STARTED, RoomConstants.STATE_ADMITS_JOINS));
            joinRoom(late, code);
            readJoined(host);
        }

        @Test
        @DisplayName("A join by code into another family is refused with its family, or as not found for an older client")
        void testJoinOtherFamily() {
            String rac2 = createRoom(connect("Qwark"), "Oozla", RAC2);
            String rac1 = connect("Ratchet").create();

            Client newer = connect("Clank");

            newer.send(PartyRequests.join(rac2, RAC1));

            InputBuffer error = newer.receive(Packets.ERROR);

            Assertions.assertEquals(Opcodes.Error.OTHER_GAME, Opcodes.Error.get(error.readUnsignedByte()));
            Assertions.assertEquals(RAC2, error.readString());
            Assertions.assertEquals(0, error.size());

            // An older client knows no such reason, and plays Ratchet & Clank 1.
            Client older = connect("Angela");

            older.send(new PartyPacket(Opcodes.Party.JOIN, rac2));
            Assertions.assertEquals(Opcodes.Error.PARTY_NOT_FOUND, older.receiveError());

            // Going Commando cannot join a Ratchet & Clank 1 party either.
            Client going = connect("Nefarious");

            going.send(PartyRequests.join(rac1, RAC2));
            Assertions.assertEquals(Opcodes.Error.OTHER_GAME, Opcodes.Error.get(going.receive(Packets.ERROR).readUnsignedByte()));

            // Its own family's party takes it, as the code is the same.
            going.send(PartyRequests.join(rac2, RAC2));
            Assertions.assertEquals(rac2, going.receiveParty(Opcodes.Party.INFO).readString());
        }

        @Test
        @DisplayName("A family with a space or over the limit closes the connection")
        void testInvalidFamily() {
            for (String family : new String[] { "rac 1", "x".repeat(PartyConstants.MAX_FAMILY_LENGTH + 1) }) {
                Client client = connect("Ratchet");

                client.send(PartyRequests.join("ABCDEF", family));

                Assertions.assertFalse(client.channel.isActive());
            }
        }
    }

    @Nested
    @DisplayName("Find Tests")
    class FindTests {
        @Test
        @DisplayName("Match finding fills a waiting party, created or found, up to its limit")
        void testFind() {
            Client host = connect("Ratchet");

            host.create();

            // A created party waits for finders as well as for its code.
            Client finder = connect("Clank");

            finder.send(new PartyPacket(Opcodes.Party.FIND));

            InputBuffer info = finder.receiveParty(Opcodes.Party.INFO);

            info.readString();
            Assertions.assertEquals(host.id, info.readInt());
            Assertions.assertEquals(2, info.readUnsignedByte());
            Assertions.assertEquals(finder.id, host.receiveParty(Opcodes.Party.JOINED).readInt());

            // Later finders fill that party up to its limit.
            for (int i = 3; i <= PartyConstants.MAX_PARTY_SIZE; i++) {
                Client member = connect("Member" + i);

                member.send(new PartyPacket(Opcodes.Party.FIND));

                InputBuffer joined = member.receiveParty(Opcodes.Party.INFO);

                joined.readString();
                Assertions.assertEquals(host.id, joined.readInt());
                Assertions.assertEquals(i, joined.readUnsignedByte());
            }

            // A full party sends the next finder to its own party.
            Client late = connect("Qwark");

            late.send(new PartyPacket(Opcodes.Party.FIND));

            InputBuffer own = late.receiveParty(Opcodes.Party.INFO);

            own.readString();
            Assertions.assertEquals(late.id, own.readInt());

            late.send(new PartyPacket(Opcodes.Party.FIND));
            Assertions.assertEquals(Opcodes.Error.ALREADY_IN_PARTY, late.receiveError());
        }

        @Test
        @DisplayName("Match finding only fills a party of the finder's family")
        void testFindByFamily() {
            Client host = connect("Ratchet");
            String rac1 = host.create();

            Client going = connect("Qwark");

            going.send(PartyRequests.find(RAC2));

            InputBuffer own = going.receiveParty(Opcodes.Party.INFO);
            String rac2 = own.readString();

            Assertions.assertNotEquals(rac1, rac2);
            Assertions.assertEquals(going.id, own.readInt());

            // An older finder plays Ratchet & Clank 1, so it gets that party.
            Client older = connect("Clank");

            older.send(new PartyPacket(Opcodes.Party.FIND));
            Assertions.assertEquals(rac1, older.receiveParty(Opcodes.Party.INFO).readString());

            Assertions.assertEquals(List.of(rac2), Listing.getCodes(Listing.request(connect("Viewer"), RAC2)));
        }

        @Test
        @DisplayName("Match finding does not put a removed player back in that party")
        void testFindSkipsTheKicked() {
            Client host = connect("Ratchet");
            Client member = connect("Clank");
            String code = host.create();

            member.join(code, 2);
            host.receiveParty(Opcodes.Party.JOINED);
            host.send(new PartyPacket(Opcodes.Party.KICK, member.id));
            member.receiveParty(Opcodes.Party.KICKED);
            host.receiveParty(Opcodes.Party.LEFT);

            member.send(new PartyPacket(Opcodes.Party.FIND));

            InputBuffer info = member.receiveParty(Opcodes.Party.INFO);

            Assertions.assertNotEquals(code, info.readString());
            host.assertSilent();
        }
    }

    @Nested
    @DisplayName("Departure Tests")
    class DepartureTests {
        @Test
        @DisplayName("Leaving a party works however many requests came before it")
        void testLeaveOverRate() {
            Client host = connect("Ratchet");
            Client peer = connect("Clank");

            peer.join(host.create(), 2);
            host.receiveParty(Opcodes.Party.JOINED);

            for (int i = 0; i <= PartyConstants.PARTY_BURST; i++) peer.send(new PartyPacket(Opcodes.Party.LIST));
            peer.send(new PartyPacket(Opcodes.Party.LEAVE));

            Assertions.assertEquals(peer.id, host.receiveParty(Opcodes.Party.LEFT).readInt());
        }

        @Test
        @DisplayName("The host removes a member: it is told, the others hear it left, it stays connected")
        void testKick() {
            Client host = connect("Ratchet");
            Client first = connect("Clank");
            Client second = connect("Qwark");
            String code = host.create();

            first.join(code, 2);
            host.receiveParty(Opcodes.Party.JOINED);
            second.join(code, 3);
            host.receiveParty(Opcodes.Party.JOINED);
            first.receiveParty(Opcodes.Party.JOINED);

            host.send(new PartyPacket(Opcodes.Party.KICK, first.id));

            first.receiveParty(Opcodes.Party.KICKED);
            Assertions.assertEquals(first.id, host.receiveParty(Opcodes.Party.LEFT).readInt());
            Assertions.assertEquals(first.id, second.receiveParty(Opcodes.Party.LEFT).readInt());

            first.assertSilent();
            Assertions.assertTrue(first.channel.isActive());

            // Out of the party its data goes nowhere; kicks are no ban.
            first.send(new PartyPacket(Opcodes.Party.LEAVE));
            Assertions.assertEquals(Opcodes.Error.NOT_IN_PARTY, first.receiveError());

            first.join(code, 3);
            host.receiveParty(Opcodes.Party.JOINED);
            second.receiveParty(Opcodes.Party.JOINED);
        }

        @Test
        @DisplayName("Only the host removes, nobody removes the host, and a stranger's id does nothing")
        void testRefusals() {
            Client host = connect("Ratchet");
            Client first = connect("Clank");
            Client second = connect("Qwark");
            Client outsider = connect("Skid");
            String code = host.create();

            first.join(code, 2);
            host.receiveParty(Opcodes.Party.JOINED);
            second.join(code, 3);
            host.receiveParty(Opcodes.Party.JOINED);
            first.receiveParty(Opcodes.Party.JOINED);

            first.send(new PartyPacket(Opcodes.Party.KICK, second.id));
            Assertions.assertEquals(Opcodes.Error.NOT_HOST, first.receiveError());

            first.send(new PartyPacket(Opcodes.Party.KICK, host.id));
            Assertions.assertEquals(Opcodes.Error.NOT_HOST, first.receiveError());

            outsider.send(new PartyPacket(Opcodes.Party.KICK, first.id));
            Assertions.assertEquals(Opcodes.Error.NOT_IN_PARTY, outsider.receiveError());

            // The host itself, and an id no member has: silently left alone.
            host.send(new PartyPacket(Opcodes.Party.KICK, host.id));
            host.send(new PartyPacket(Opcodes.Party.KICK, outsider.id));

            host.assertSilent();
            first.assertSilent();
            second.assertSilent();
            outsider.assertSilent();
        }
    }
}
