package com.openrac.server.game.party;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.out.HelloPacket;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.Client;
import com.openrac.server.ClientTestCase;
import com.openrac.server.PartyRequests;

/**
 * Checks which clients can share a party, across releases of the game and of the relay protocol.
 */

@DisplayName("Admission Rules Tests")
class AdmissionRulesTests extends ClientTestCase {
    @Nested
    @DisplayName("Protocol Tests")
    class ProtocolTests {
        @Test
        @DisplayName("Another relay protocol is refused, and an older client is one")
        void testProtocol() {
            Client host = connectModern("Ratchet");
            String code = createRoom(host);
            Client other = connectModern("Clank", CapabilityConstants.CLIENT_SLOTS, PROTOCOL + 1, 8);
            Client old = connect("Qwark");

            other.send(PartyRequests.join(code, FAMILY));
            Assertions.assertEquals("protocol " + PROTOCOL, readError(other, Opcodes.Error.INCOMPATIBLE));

            old.send(PartyRequests.join(code, FAMILY));
            Assertions.assertEquals("protocol " + PROTOCOL, readError(old, Opcodes.Error.INCOMPATIBLE));
        }
    }

    @Nested
    @DisplayName("Width Tests")
    class WidthTests {
        @Test
        @DisplayName("A game that shows fewer slots than the room is refused")
        void testWidth() {
            Client host = connectModern("Ratchet");
            String code = createRoom(host);
            Client narrow = connectModern("Clank", CapabilityConstants.CLIENT_SLOTS, PROTOCOL, 16);

            narrow.send(PartyRequests.join(code, FAMILY));
            Assertions.assertEquals("width " + WIDTH, readError(narrow, Opcodes.Error.INCOMPATIBLE));
        }

        @Test
        @DisplayName("A game that names no width is kept out of rooms wider than the disc's, also of a list")
        void testUnsaid() {
            // Only the width tells these two apart.
            Client host = connectModern("Ratchet", CapabilityConstants.CLIENT_KEEPS_ALIVE, 0, WIDTH);
            String code = createRoom(host, "Room", FAMILY);
            Client old = connect("Clank");

            old.send(PartyRequests.join(code, FAMILY));
            Assertions.assertEquals("width " + WIDTH, readError(old, Opcodes.Error.INCOMPATIBLE));

            old.send(PartyRequests.list(FAMILY, 0));
            Assertions.assertEquals(0, old.receiveParty(Opcodes.Party.LIST).readUnsignedByte());
        }
    }

    @Nested
    @DisplayName("Older Client Tests")
    class OlderTests {
        @Test
        @DisplayName("An older client gets a seat in the disc's room and its own back after leaving")
        void testRejoin() {
            Client host = connect("Ratchet");
            Client member = connect("Clank");
            String code = createRoom(host, "Room", FAMILY);

            for (int i = 0; i < 2; i++) {
                member.send(PartyRequests.join(code, FAMILY));
                Assertions.assertEquals(code, member.receiveParty(Opcodes.Party.INFO).readString());
                member.send(new PartyPacket(Opcodes.Party.LEAVE));
            }
        }

        @Test
        @DisplayName("Older clients still play together, as before")
        void testOlder() {
            Client host = connect("Ratchet");
            Client member = connect("Clank");

            member.join(host.create(), 2);
            host.receiveParty(Opcodes.Party.JOINED);
            host.assertSilent();
        }

        @Test
        @DisplayName("Older and newer Ratchet & Clank 1 clients still play together")
        void testOlderClients() {
            String older = connect("Ratchet").create();
            String newer = createRoom(connect("Clank"), "Veldin", RAC1);

            Client member = connect("Qwark");

            member.send(PartyRequests.join(older, RAC1));
            Assertions.assertEquals(older, member.receiveParty(Opcodes.Party.INFO).readString());

            connect("Angela").join(newer, 2);
        }
    }

    @Nested
    @DisplayName("Game Tests")
    class GameTests {
        private static final String ARENA = "rac4-60-1";

        @Test
        @DisplayName("Nobody opens, enters or lists a room of the other online game")
        void testFamilies() {
            Client gladiator = connectGame("Ratchet", "rac4-online-1");
            Client ranger = connectGame("Clank", "rac3-online-1");

            // Clients that name no game are older than Deadlocked's.
            check(connect("Qwark"), ARENA);
            check(ranger, ARENA);

            // The families of old builds are Up Your Arsenal's too.
            for (String family : new String[] {FAMILY, "rac3-pal-1", "rac3-ntsc-1"}) check(connectGame("Slim", "rac4-online-1"), family);

            String code = createRoom(gladiator, "Arena", ARENA);
            Client other = connectGame("Angela", "rac4-online-1");

            other.send(PartyRequests.join(code, ARENA));
            Assertions.assertEquals(code, other.receiveParty(Opcodes.Party.INFO).readString());
        }

        /**
         * @param client A client.
         * @param family Another game's family, which every request has to be refused for.
         */

        private void check(Client client, String family) {
            for (PartyPacket request : new PartyPacket[] {PartyRequests.create("Room", family), PartyRequests.join("ABCDEF", family),
                    PartyRequests.find(family), PartyRequests.list(family, 0)}) {
                client.send(request);
                readError(client, Opcodes.Error.OTHER_GAME);
            }
        }

        /**
         * @param name A display name.
         * @param version The version its game names.
         * @return The client, its greeting read.
         */

        private Client connectGame(String name, String version) {
            Client client = open();

            client.send(new HelloPacket(version, name, CapabilityConstants.CLIENT_RESUMES));
            client.readGreeting();

            return client;
        }

        @Test
        @DisplayName("A token gives a seat back to the same game only")
        void testResume() {
            Client host = connectGame("Ratchet", "rac4-online-1");
            Client member = connectGame("Clank", "rac4-online-1");
            String code = createRoom(host, "Arena", ARENA);

            member.send(PartyRequests.join(code, ARENA));
            member.receiveParty(Opcodes.Party.INFO);
            member.channel.close();

            Client stranger = connectGame("Clank", "rac3-online-1");

            stranger.send(PartyRequests.resume(code, member.id, member.resumeToken));
            Assertions.assertEquals(Opcodes.Error.RESUME_REFUSED, stranger.receiveError());

            Client back = connectGame("Clank", "rac4-online-1");

            back.send(PartyRequests.resume(code, member.id, member.resumeToken));
            back.readGreeting();
            Assertions.assertEquals(member.id, back.id);
        }
    }
}
