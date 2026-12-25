package com.openrac.server.controllers;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.openrac.common.model.games.OnlineGame;
import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.system.constants.RoomConstants;
import com.openrac.server.Client;
import com.openrac.server.ClientTestCase;
import com.openrac.server.Listing;
import com.openrac.server.PartyRequests;
import com.openrac.server.system.constants.PartyConstants;

import java.util.List;

/**
 * Checks which parties a list shows, in which order, and what a host may add to its own.
 */

@DisplayName("Listing Controller Tests")
class ListingControllerTests extends ClientTestCase {
    @Nested
    @DisplayName("List Tests")
    class ListTests {
        @Test
        @DisplayName("An empty list is a zero count")
        void testEmptyList() {
            Client client = connect("Ratchet");

            Assertions.assertEquals(0, Listing.request(client).size());
        }

        @Test
        @DisplayName("A listing carries the code, host name, counts and description")
        void testListingLayout() {
            Client host = connect("Ratchet");
            Client viewer = connect("Clank");

            host.send(new PartyPacket(Opcodes.Party.CREATE, "Chill run"));

            String code = host.receiveParty(Opcodes.Party.INFO).readString();

            viewer.send(new PartyPacket(Opcodes.Party.LIST));

            InputBuffer payload = viewer.receiveParty(Opcodes.Party.LIST);

            Assertions.assertEquals(1, payload.readUnsignedByte());
            Assertions.assertEquals(code, payload.readString());
            Assertions.assertEquals("Ratchet", payload.readString());
            Assertions.assertEquals(1, payload.readUnsignedByte());
            Assertions.assertEquals(PartyConstants.MAX_PARTY_SIZE, payload.readUnsignedByte());
            Assertions.assertEquals("Chill run", payload.readString());
            Assertions.assertEquals(0, payload.size());
        }

        @Test
        @DisplayName("Parties come oldest first, created and found alike")
        void testOrder() {
            Client first = connect("Ratchet");
            Client second = connect("Clank");
            Client viewer = connect("Qwark");

            first.send(new PartyPacket(Opcodes.Party.CREATE, "First"));
            second.send(new PartyPacket(Opcodes.Party.CREATE, "Second"));

            String firstCode = first.receiveParty(Opcodes.Party.INFO).readString();
            String secondCode = second.receiveParty(Opcodes.Party.INFO).readString();

            List<Listing> listed = Listing.request(viewer);

            Assertions.assertEquals(2, listed.size());
            Assertions.assertEquals(firstCode, listed.get(0).code());
            Assertions.assertEquals("First", listed.get(0).description());
            Assertions.assertEquals(secondCode, listed.get(1).code());

            // A party that match finding made is listed too, with no description.
            Client finder = connect("Nefarious");

            first.channel.close();
            second.channel.close();
            finder.send(new PartyPacket(Opcodes.Party.FIND));

            String foundCode = finder.receiveParty(Opcodes.Party.INFO).readString();

            listed = Listing.request(viewer);

            Assertions.assertEquals(1, listed.size());
            Assertions.assertEquals(foundCode, listed.get(0).code());
            Assertions.assertEquals("", listed.get(0).description());
        }

        @Test
        @DisplayName("Full parties and the requester's own party are left out")
        void testFilters() {
            Client host = connect("Ratchet");
            String code = host.create();
            Client viewer = connect("Clank");

            // The host is in the only party, so it sees nothing.
            Assertions.assertEquals(0, Listing.request(host).size());
            Assertions.assertEquals(1, Listing.request(viewer).size());

            // Members count as room taken, and the count follows.
            viewer.join(code, 2);
            Assertions.assertEquals(0, Listing.request(viewer).size());

            Client outsider = connect("Qwark");

            Assertions.assertEquals(2, Listing.request(outsider).get(0).members());

            for (int i = 2; i < PartyConstants.MAX_PARTY_SIZE; i++) connect("Member" + i).join(code, i + 1);

            Assertions.assertEquals(0, Listing.request(outsider).size());
        }

        @Test
        @DisplayName("A member sees other parties with room, not its own")
        void testMemberSeesOthers() {
            Client host = connect("Ratchet");
            Client other = connect("Clank");
            Client member = connect("Qwark");

            member.join(host.create(), 2);

            String otherCode = other.create();
            List<Listing> listed = Listing.request(member);

            Assertions.assertEquals(1, listed.size());
            Assertions.assertEquals(otherCode, listed.get(0).code());
        }

        @Test
        @DisplayName("A list carries at most the listed-parties limit")
        void testCap() {
            for (int i = 0; i < PartyConstants.MAX_LISTED_PARTIES + 3; i++) connect("Host" + i).create();

            Assertions.assertEquals(PartyConstants.MAX_LISTED_PARTIES, Listing.request(connect("Viewer")).size());
        }

        @Test
        @DisplayName("A list shows only the asker's game family, and none named is Ratchet & Clank 1")
        void testListByFamily() {
            String older = connect("Ratchet").create();
            String newer = createRoom(connect("Clank"), "Veldin", RAC1);
            String rac2 = createRoom(connect("Qwark"), "Oozla", RAC2);

            createRoom(connect("Angela"), "Endako", "rac2-pal-1");

            Client viewer = connect("Viewer");

            Assertions.assertEquals(List.of(older, newer), Listing.getCodes(Listing.request(viewer)));
            Assertions.assertEquals(List.of(older, newer), Listing.getCodes(Listing.request(viewer, RAC1)));
            Assertions.assertEquals(List.of(rac2), Listing.getCodes(Listing.request(viewer, RAC2)));
            Assertions.assertEquals(List.of(), Listing.getCodes(Listing.request(viewer, "rac3-1")));
        }

        @Test
        @DisplayName("A family's own party size is what its listings say")
        void testFamilySize() {
            Client host = connect("Ratchet");
            Client viewer = connect("Clank");

            host.send(PartyRequests.create("Room", "rac3-pal-1"));
            host.receiveParty(Opcodes.Party.INFO);

            PartyPacket list = new PartyPacket(Opcodes.Party.LIST, "rac3-pal-1");

            viewer.send(list);

            InputBuffer payload = viewer.receiveParty(Opcodes.Party.LIST);

            Assertions.assertEquals(1, payload.readUnsignedByte());
            payload.readString();
            payload.readString();
            payload.readUnsignedByte();
            // Its host says no width, so the room is the disc's.
            Assertions.assertEquals(OnlineGame.UP_YOUR_ARSENAL.getSlots(), payload.readUnsignedByte());
        }
    }

    @Nested
    @DisplayName("Advert Tests")
    class AdvertTests {
        @Test
        @DisplayName("A listing asked with adverts ends with the host's advert")
        void testListedAdvert() {
            Client host = connect("Ratchet");
            Client viewer = connect("Clank");

            host.create();
            host.send(PartyRequests.advert(new byte[] {5, 6, 7}));

            viewer.send(PartyRequests.list(RAC1, RoomConstants.LIST_ADVERTS));

            InputBuffer payload = viewer.receiveParty(Opcodes.Party.LIST);

            Assertions.assertEquals(1, payload.readUnsignedByte());
            payload.readString();
            Assertions.assertEquals("Ratchet", payload.readString());
            payload.readUnsignedByte();
            payload.readUnsignedByte();
            payload.readString();
            Assertions.assertEquals(0, payload.readUnsignedByte());
            Assertions.assertEquals(3, payload.readUnsignedByte());
            Assertions.assertArrayEquals(new byte[] {5, 6, 7}, payload.readRemainingBytes());
        }

        @Test
        @DisplayName("A listing asked without adverts keeps its old layout")
        void testListWithoutAdverts() {
            Client host = connect("Ratchet");
            Client viewer = connect("Clank");

            host.create();
            host.send(PartyRequests.advert(new byte[] {5}));

            viewer.send(PartyRequests.list(RAC1, 0));

            InputBuffer payload = viewer.receiveParty(Opcodes.Party.LIST);

            Assertions.assertEquals(1, payload.readUnsignedByte());
            payload.readString();
            payload.readString();
            payload.readUnsignedByte();
            payload.readUnsignedByte();
            payload.readString();
            Assertions.assertEquals(0, payload.size());
        }

        @Test
        @DisplayName("Only a host in a party sets an advert")
        void testRefusals() {
            Client loner = connect("Ratchet");

            loner.send(PartyRequests.advert(new byte[] {1}));
            Assertions.assertEquals(Opcodes.Error.NOT_IN_PARTY, loner.receiveError());

            Client host = connect("Clank");
            Client member = connect("Qwark");

            gather(host, member);

            member.send(PartyRequests.advert(new byte[] {1}));
            Assertions.assertEquals(Opcodes.Error.NOT_HOST, member.receiveError());
        }

        @Test
        @DisplayName("An advert over the limit closes the connection")
        void testOversized() {
            Client host = connect("Ratchet");

            host.create();
            host.send(PartyRequests.advert(new byte[PartyConstants.MAX_ADVERT_LENGTH + 1]));

            Assertions.assertFalse(host.channel.isActive());
        }
    }
}
