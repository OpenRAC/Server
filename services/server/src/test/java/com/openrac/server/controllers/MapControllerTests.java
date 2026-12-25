package com.openrac.server.controllers;

import io.netty.buffer.ByteBuf;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.party.MatchState;
import com.openrac.common.net.packets.out.MapsPacket;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.net.packets.out.RelayPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.Client;
import com.openrac.server.MapTestCase;
import com.openrac.server.PartyRequests;
import com.openrac.server.game.maps.CustomMap;
import com.openrac.server.game.party.Party;
import com.openrac.server.game.rac3.RoomSettings;
import com.openrac.server.game.session.Session;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

/**
 * Checks who hears of custom maps, who may pick one and what a room with one keeps.
 */

@DisplayName("Map Controller Tests")
class MapControllerTests extends MapTestCase {
    /**
     * @param client A client in a room.
     * @return The room.
     */

    private static Party getParty(Client client) {
        return SessionController.get(client.id).getParty();
    }

    @Nested
    @DisplayName("Offer Tests")
    class OfferTests {
        @Test
        @DisplayName("A client with the extension gets the maps after the greeting")
        void testOffer() {
            publish(docks, ruins);

            Client client = connectExtended("Ratchet", CapabilityConstants.EXT_MAPS);

            readOffer(client, docks, ruins);
            client.assertSilent();
        }

        @Test
        @DisplayName("A server without any map still offers, so a menu can say so")
        void testEmptyOffer() {
            publish();

            Client client = connectExtended("Ratchet", CapabilityConstants.EXT_MAPS);
            InputBuffer offer = receiveMaps(client, Opcodes.Maps.OFFER);

            Assertions.assertEquals(17, offer.size());
        }

        @Test
        @DisplayName("Other clients hear nothing")
        void testOldClients() {
            publish(docks);

            connect("Ratchet").assertSilent();
            connectModern("Clank").assertSilent();
            // The bit another change uses is not this one.
            connectExtended("Qwark", 0x8000).assertSilent();
        }

        @Test
        @DisplayName("Everybody with an offer gets a new one when the folder changes, with the same ticket")
        void testUpdate() {
            publish(docks);

            Client client = connectExtended("Ratchet", CapabilityConstants.EXT_MAPS);
            Client other = connectExtended("Clank", CapabilityConstants.EXT_MAPS);
            Client old = connectModern("Qwark");
            byte[] ticket = readOffer(client, docks);

            Assertions.assertFalse(Arrays.equals(ticket, readOffer(other, docks)));
            publish(docks);
            client.assertSilent();

            publish(docks, ruins);
            Assertions.assertArrayEquals(ticket, readOffer(client, docks, ruins));
            readOffer(other, docks, ruins);
            old.assertSilent();
        }

        @ParameterizedTest
        @ValueSource(ints = {0, 1, 2, 3, 4, 5, 6, 255})
        @DisplayName("No maps packet is taken from a client without an offer")
        void testWithoutOffer(int opcode) {
            publish(docks);

            Client client = connectModern("Ratchet");
            byte[] payload = new byte[53];

            payload[0] = (byte) Packets.MAPS.ordinal();
            payload[1] = (byte) opcode;
            client.send(new RawPacket(payload));
            Assertions.assertFalse(client.channel.isActive());
        }
    }

    /**
     * A packet with any bytes.
     */

    private static final class RawPacket extends OutgoingPacket {
        RawPacket(byte[] payload) {
            super(payload[0]);

            for (int i = 1; i < payload.length; i++) writeUnsignedByte(payload[i] & 0xff);
        }
    }

    @Nested
    @DisplayName("Room Map Tests")
    class RoomMapTests {
        @Test
        @DisplayName("The host picks a map and every member hears it")
        void testPick() {
            publish(docks, ruins);

            Client host = connectMaps("Ratchet");
            Client member = connectMaps("Clank");
            String code = createRoom(host);

            joinMapRoom(member, code, 0);
            readJoined(host);

            int revision = getParty(host).getSettings().getRevision();

            sendRoomMap(host, docks.number());
            assertRoomMap(host, docks.number());
            assertRoomMap(member, docks.number());
            // Whoever looked at the room before must look again.
            Assertions.assertNotEquals(revision, getParty(host).getSettings().getRevision());

            // The room keeps it from then on.
            sendRoomMap(host, ruins.number());
            assertRoomMap(host, docks.number());
            sendRoomMap(host, 0);
            assertRoomMap(host, docks.number());
            member.assertSilent();
        }

        @Test
        @DisplayName("Only the host may pick, and only in a room")
        void testHostOnly() {
            publish(docks);

            Client host = connectMaps("Ratchet");
            Client member = connectMaps("Clank");

            sendRoomMap(member, docks.number());
            Assertions.assertEquals(Opcodes.Error.NOT_IN_PARTY, member.receiveError());

            joinMapRoom(member, createRoom(host), 0);
            readJoined(host);
            sendRoomMap(member, docks.number());
            Assertions.assertEquals(Opcodes.Error.NOT_HOST, member.receiveError());
            host.assertSilent();
            Assertions.assertFalse(getParty(host).getSettings().getMap().isCustom());
        }

        @ParameterizedTest
        @ValueSource(ints = {0, 8, 9, 65_535})
        @DisplayName("A number that is not on offer is refused")
        void testUnknownNumber(int number) {
            publish(docks);

            Client host = connectMaps("Ratchet");

            createRoom(host);
            sendRoomMap(host, number);
            assertRoomMap(host, 0);
            Assertions.assertFalse(getParty(host).getSettings().getMap().isCustom());
        }

        @Test
        @DisplayName("No map is picked over the head of a member who cannot have it")
        void testOldMember() {
            publish(docks);

            Client host = connectMaps("Ratchet");
            Client member = connectModern("Clank");

            joinRoom(member, createRoom(host));
            readJoined(host);
            sendRoomMap(host, docks.number());
            assertRoomMap(host, 0);
            member.assertSilent();
        }

        @Test
        @DisplayName("No map is picked during a match")
        void testStaging() {
            publish(docks);

            Client host = connectMaps("Ratchet");

            createRoom(host);
            getParty(host).setState(MatchState.STARTED, true);
            sendRoomMap(host, docks.number());

            // The state's own notices come first.
            InputBuffer last = null;

            while (!host.channel.outboundMessages().isEmpty()) {
                InputBuffer payload = receiveAny(host);

                // Only the last packet matters.
                if (payload.size() == 8) last = payload;
            }

            Assertions.assertNotNull(last);
            Assertions.assertEquals(Packets.MAPS.ordinal(), last.readUnsignedByte());
            Assertions.assertFalse(getParty(host).getSettings().getMap().isCustom());
        }

        @Test
        @DisplayName("Settings and map must name the same level, whichever came first")
        void testBase() {
            publish(docks);

            Client host = connectMaps("Ratchet");
            Client member = connectMaps("Clank");
            String code = createRoom(host);

            joinMapRoom(member, code, 0);
            readJoined(host);
            // The settings name level 45, the map stands in for 41.
            relay(host, RoomSettings.create(1, 45, 2, 0, 1));
            member.receive(Packets.RELAY);
            sendRoomMap(host, docks.number());
            assertRoomMap(host, 0);

            relay(host, RoomSettings.create(2, 41, 2, 0, 1));
            member.receive(Packets.RELAY);
            sendRoomMap(host, docks.number());
            assertRoomMap(host, docks.number());
            assertRoomMap(member, docks.number());

            // Another level than the map's base does not get through.
            relay(host, RoomSettings.create(3, 45, 2, 0, 1));
            member.assertSilent();
            relay(host, RoomSettings.create(4, 41, 2, 0, 1));
            member.receive(Packets.RELAY);
        }

        /**
         * Relays settings to the room.
         * @param host The host.
         * @param settings The settings.
         */

        private void relay(Client host, byte[] settings) {
            host.send(new RelayPacket(0, settings));
        }
    }

    /**
     * Reads the next packet, whatever it is.
     * @param client The client.
     * @return The packet with its id.
     */

    private static InputBuffer receiveAny(Client client) {
        ByteBuf length = client.channel.readOutbound();
        ByteBuf body = client.channel.readOutbound();
        byte[] bytes = new byte[body.readableBytes()];

        body.readBytes(bytes);
        length.release();
        body.release();

        return new InputBuffer(bytes);
    }

    @Nested
    @DisplayName("Member Tests")
    class MemberTests {
        @Test
        @DisplayName("States reach the others, and a newcomer hears all of them")
        void testProgress() {
            publish(docks);

            Client host = connectMaps("Ratchet");
            Client member = connectMaps("Clank");
            Client late = connectMaps("Qwark");
            String code = createRoom(host, docks);

            sendProgress(host, docks.number(), 200);
            joinMapRoom(member, code, docks.number(), host.id, 200);
            readJoined(host);

            sendProgress(member, docks.number(), 35);
            assertMember(host, member.id, 35);
            // The same state is no news, other maps are not the room's.
            sendProgress(member, docks.number(), 35);
            sendProgress(member, ruins.number(), 80);
            host.assertSilent();
            member.assertSilent();

            joinMapRoom(late, code, docks.number(), host.id, 200, member.id, 35);
        }

        @Test
        @DisplayName("Nobody is told about files in a room on the disc's maps")
        void testDiscMap() {
            publish(docks);

            Client host = connectMaps("Ratchet");
            Client member = connectMaps("Clank");

            joinMapRoom(member, createRoom(host), 0);
            readJoined(host);
            sendProgress(member, docks.number(), 35);
            sendProgress(member, 0, 35);
            host.assertSilent();
        }

        @Test
        @DisplayName("A flood of states is cut off, and a wrong one closes the connection")
        void testFlood() {
            publish(docks);

            Client host = connectMaps("Ratchet");
            Client member = connectMaps("Clank");

            joinMapRoom(member, createRoom(host, docks), docks.number(), host.id, 0);
            readJoined(host);

            for (int i = 1; i <= 25; i++) sendProgress(member, docks.number(), i);

            int heard = 0;

            while (!host.channel.outboundMessages().isEmpty()) {
                receiveMaps(host, Opcodes.Maps.MEMBER);
                heard++;
            }

            Assertions.assertTrue(heard >= 10 && heard < 15, "Heard " + heard);

            sendProgress(host, docks.number(), 101);
            Assertions.assertFalse(host.channel.isActive());
        }

        @Test
        @DisplayName("A game without custom maps is told why it cannot join")
        void testIncompatible() {
            publish(docks);

            Client host = connectMaps("Ratchet");
            String code = createRoom(host, docks);
            Client old = connectModern("Clank");

            old.send(PartyRequests.join(code, FAMILY));
            Assertions.assertEquals("custom maps", readError(old, Opcodes.Error.INCOMPATIBLE));
            host.assertSilent();
        }

        @Test
        @DisplayName("Match finding opens a new room instead")
        void testFind() {
            publish(docks);

            Client host = connectMaps("Ratchet");
            String code = createRoom(host, docks);
            Client finder = connectMaps("Clank");

            finder.send(PartyRequests.find(FAMILY));
            Assertions.assertNotEquals(code, finder.receiveParty(Opcodes.Party.INFO).readString());
            host.assertSilent();
        }

        @Test
        @DisplayName("A new host keeps the map, and may not change it")
        void testHostChange() {
            publish(docks, ruins);

            Client host = connectMaps("Ratchet");
            Client member = connectMaps("Clank");
            Client late = connectMaps("Qwark");
            String code = createRoom(host, docks);

            joinMapRoom(member, code, docks.number(), host.id, 0);
            sendProgress(member, docks.number(), 200);
            host.send(new PartyPacket(Opcodes.Party.LEAVE));
            drain(member);

            Assertions.assertEquals(member.id, getParty(member).getHost().getId());
            sendRoomMap(member, ruins.number());
            assertRoomMap(member, docks.number());
            // The one who left is not listed any more.
            joinMapRoom(late, code, docks.number(), member.id, 200);
        }

        @Test
        @DisplayName("A member who drops and comes back hears the map and every state again")
        void testResume() {
            publish(docks);

            Client host = connectMaps("Ratchet");
            Client member = connectExtended("Clank", CapabilityConstants.EXT_MAPS);
            byte[] ticket = readOffer(member, docks);
            String code = createRoom(host, docks);

            joinMapRoom(member, code, docks.number(), host.id, 0);
            sendProgress(member, docks.number(), 50);
            sendProgress(host, docks.number(), 200);
            assertMember(member, host.id, 200);

            int id = member.id;

            member.channel.close();
            drain(host);

            // The file goes in between, but the room still plays it.
            publish(ruins);
            readOffer(host, ruins, docks);

            Client back = connectExtended("Clank", CapabilityConstants.EXT_MAPS);

            readOffer(back, ruins);
            back.send(PartyRequests.resume(code, id, member.resumeToken));
            back.readGreeting();
            Assertions.assertEquals(id, back.id);
            // The old ticket is the one that counts again.
            Assertions.assertArrayEquals(ticket, readOffer(back, ruins, docks));
            back.receiveParty(Opcodes.Party.INFO);
            assertRoomMap(back, docks.number());
            assertMember(back, host.id, 200);

            Session session = SessionController.get(id);

            Assertions.assertEquals(50, session.getParty().getSettings().getMap().getState(session));
        }

        @Test
        @DisplayName("A map without its file stays for the room that plays it, and for nobody else")
        void testRemovedFile() {
            publish(docks);

            Client host = connectMaps("Ratchet");
            String code = createRoom(host, docks);

            publish();
            Assertions.assertEquals(List.of(docks), MapController.getUsed());
            host.assertSilent();

            Client member = connectMaps("Clank");

            // It learns of the map before the room names it.
            member.send(PartyRequests.join(code, FAMILY));
            readOffer(member, docks);
            member.receiveParty(Opcodes.Party.INFO);
            assertRoomMap(member, docks.number());
            assertMember(member, host.id, 0);
            Assertions.assertNotNull(MapController.find(SessionController.get(member.id), docks.digest()));

            // The room ends, and the map with it.
            member.send(new PartyPacket(Opcodes.Party.LEAVE));
            host.send(new PartyPacket(Opcodes.Party.LEAVE));
            Assertions.assertEquals(List.of(), MapController.getUsed());
            Assertions.assertNull(MapController.find(SessionController.get(host.id), docks.digest()));
            drain(host);
            publish();
            Assertions.assertEquals(17, receiveMaps(host, Opcodes.Maps.OFFER).size());
        }

        @Test
        @DisplayName("One offer never holds more than 64 maps, the room's among them")
        void testOfferLimit() {
            CustomMap[] many = new CustomMap[64];

            for (int i = 0; i < many.length; i++) many[i] = new CustomMap(100 + i, new byte[32], ruins.header(), ruins.content());

            publish(docks);

            Client host = connectMaps("Ratchet");

            createRoom(host, docks);
            publish(many);

            List<CustomMap> expected = new ArrayList<>(List.of(many).subList(0, 63));

            expected.add(docks);
            readOffer(host, expected.toArray(CustomMap[]::new));
        }

        /**
         * Throws away what a client was sent.
         * @param client The client.
         */

        private void drain(Client client) {
            while (!client.channel.outboundMessages().isEmpty()) receiveAny(client);
        }
    }

    @Nested
    @DisplayName("Option Tests")
    class OptionTests {
        @Test
        @DisplayName("With the option off a client with the extension gets every byte as one without")
        void testOff() {
            List<String> old = play(0);

            Assertions.assertEquals(old, play(CapabilityConstants.EXT_MAPS));
            Assertions.assertFalse(old.isEmpty());

            // With maps on the same game shows that the test would notice.
            publish(docks);
            Assertions.assertEquals(old, play(0));
            Assertions.assertNotEquals(old, play(CapabilityConstants.EXT_MAPS));
        }

        /**
         * Plays a short game and writes down every packet.
         * @param extension The bit both clients set besides the others.
         * @return The packets, without the values that are drawn anew.
         */

        private List<String> play(int extension) {
            List<String> packets = new ArrayList<>();
            Client host = greet("Ratchet", extension, packets);
            Client member = greet("Clank", extension, packets);

            host.send(PartyRequests.create("Room", FAMILY));

            String code = getParty(host).getCode();

            member.send(PartyRequests.join(code, FAMILY));
            host.send(new RelayPacket(0, RoomSettings.create(1, 41, 2, 0, 1)));
            host.send(PartyRequests.list(FAMILY, 1));
            host.send(new PartyPacket(Opcodes.Party.LEAVE));
            member.send(PartyRequests.state(MatchState.STARTED, 0));
            member.send(new PartyPacket(Opcodes.Party.LEAVE));
            record(host, member, host.id, code, packets);
            record(member, host, member.id, code, packets);
            host.channel.close();
            member.channel.close();

            return packets;
        }

        /**
         * Connects and writes down the greeting's length, as ids and tokens are always new.
         * @param name The display name.
         * @param extension The bit it sets besides the others.
         * @param packets Where to write.
         * @return The client.
         */

        private Client greet(String name, int extension, List<String> packets) {
            Client client = connectExtended(name, extension | CapabilityConstants.EXT_FILTERS);

            // A small last byte looks like other numbers. Later ids are larger.
            if ((client.id & 0xFF) < 100) {
                client.channel.close();
                return greet(name, extension, packets);
            }

            packets.add(name + " " + client.features + " " + client.channel.outboundMessages().size());

            // Only an offer can come here.
            while (!client.channel.outboundMessages().isEmpty()) receiveAny(client);

            return client;
        }

        /**
         * Writes down all packets of a client.
         * @param client The client.
         * @param other The other one.
         * @param id The client's session id.
         * @param code The room's join code.
         * @param packets Where to write.
         */

        private void record(Client client, Client other, int id, String code, List<String> packets) {
            // The spaces make it find whole bytes only.
            HexFormat hex = HexFormat.ofDelimiter(" ");

            while (!client.channel.outboundMessages().isEmpty())
                packets.add(hex.formatHex(receiveAny(client).readRemainingBytes())
                        .replace(hex.formatHex(ByteBuffer.allocate(4).putInt(id).array()), "[me]")
                        .replace(hex.formatHex(ByteBuffer.allocate(4).putInt(other.id).array()), "[other]")
                        .replace(hex.formatHex(code.getBytes(StandardCharsets.UTF_8)), "[code]"));
        }

        @Test
        @DisplayName("With the option off a maps packet ends the connection, before and after hello")
        void testOffPacket() {
            Client client = connectExtended("Ratchet", CapabilityConstants.EXT_MAPS);

            sendRoomMap(client, 1);
            Assertions.assertFalse(client.channel.isActive());
            client.assertSilent();

            Client stranger = open();

            stranger.send(new MapsPacket(Opcodes.Maps.GET));
            Assertions.assertFalse(stranger.channel.isActive());
            stranger.assertSilent();
        }
    }
}
