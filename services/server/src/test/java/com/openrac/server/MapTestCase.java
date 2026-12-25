package com.openrac.server;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.out.HelloPacket;
import com.openrac.common.net.packets.out.MapsPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.controllers.MapController;
import com.openrac.server.game.maps.CustomMap;
import com.openrac.server.game.maps.MapFiles;

import java.util.List;

/**
 * Plays rooms with custom maps over the wire. Custom maps are off again after each test.
 */

public abstract class MapTestCase extends ClientTestCase {
    protected static final int FEATURES = CapabilityConstants.CLIENT_RESUMES | CapabilityConstants.CLIENT_SLOTS | CapabilityConstants.CLIENT_KEEPS_ALIVE
            | CapabilityConstants.CLIENT_EXTENDED;

    protected final CustomMap docks = MapFiles.createMap(7, 41, "Neon Docks", 100_000);
    protected final CustomMap ruins = MapFiles.createMap(9, 45, "Ruins", 5_000);

    /**
     * Turns custom maps off, as they are for every other test.
     */

    @AfterEach
    void closeMaps() {
        MapController.close();
    }

    /**
     * Says hello with an extension word.
     * @param name The display name.
     * @param extensions The word.
     * @return The client, its session id and UDP offer read.
     */

    protected Client connectExtended(String name, int extensions) {
        Client client = open();
        // The settings these tests send have no second half.
        HelloPacket hello = new HelloPacket("0.1.0", name, FEATURES, PROTOCOL, "test-build", DiscRegion.PAL, 8);

        hello.writeString("none");
        hello.writeInt(extensions);
        client.send(hello);
        client.readGreeting();

        return client;
    }

    /**
     * Connects a client with custom maps to a server that has them.
     * @param name The display name.
     * @return The client, its offer read.
     */

    protected Client connectMaps(String name) {
        Client client = connectExtended(name, CapabilityConstants.EXT_MAPS);

        readOffer(client);

        return client;
    }

    /**
     * Reads the next packet, expecting a maps packet.
     * @param client The client.
     * @param expected The opcode expected.
     * @return The payload after the opcode.
     */

    protected static InputBuffer receiveMaps(Client client, Opcodes.Maps expected) {
        InputBuffer payload = client.receive(Packets.MAPS);

        Assertions.assertEquals(expected, Opcodes.Maps.get(payload.readUnsignedByte()));

        return payload;
    }

    /**
     * Reads an offer.
     * @param client The client.
     * @param expected The maps it must list, in order.
     * @return The ticket.
     */

    protected static byte[] readOffer(Client client, CustomMap... expected) {
        InputBuffer offer = receiveMaps(client, Opcodes.Maps.OFFER);
        byte[] ticket = new byte[16];

        offer.buffer().get(ticket);

        int count = offer.readUnsignedByte();

        // Most tests only need the ticket.
        if (expected.length == 0) return ticket;

        Assertions.assertEquals(expected.length, count);

        for (CustomMap map : expected) {
            byte[] digest = new byte[32];

            Assertions.assertEquals(map.number(), offer.readUnsignedShort());
            offer.buffer().get(digest);
            Assertions.assertArrayEquals(map.digest(), digest);
            Assertions.assertEquals(map.content().length, offer.readInt());
            Assertions.assertEquals(map.header().base(), offer.readUnsignedByte());
            Assertions.assertEquals(map.header().name(), offer.readString());
            Assertions.assertEquals(map.header().maker(), offer.readString());
        }

        Assertions.assertEquals(0, offer.size());

        return ticket;
    }

    /**
     * Asks for a room's map.
     * @param client The client.
     * @param number The map's number.
     */

    protected static void sendRoomMap(Client client, int number) {
        MapsPacket packet = new MapsPacket(Opcodes.Maps.ROOM_MAP);

        packet.writeShort((short) number);
        client.send(packet);
    }

    /**
     * Says how far a client is with a map.
     * @param client The client.
     * @param number The map's number.
     * @param state The state.
     */

    protected static void sendProgress(Client client, int number, int state) {
        MapsPacket packet = new MapsPacket(Opcodes.Maps.PROGRESS);

        packet.writeShort((short) number);
        packet.writeUnsignedByte(state);
        client.send(packet);
    }

    /**
     * Checks the room's map a client is told.
     * @param client The client.
     * @param number The number expected, 0 for a map of the disc.
     */

    protected static void assertRoomMap(Client client, int number) {
        InputBuffer payload = receiveMaps(client, Opcodes.Maps.ROOM_MAP);

        payload.readInt();
        Assertions.assertEquals(number, payload.readUnsignedShort());
        Assertions.assertEquals(0, payload.size());
    }

    /**
     * Checks a member's state a client is told.
     * @param client The client.
     * @param id The member's session id.
     * @param state The state expected.
     */

    protected static void assertMember(Client client, int id, int state) {
        InputBuffer payload = receiveMaps(client, Opcodes.Maps.MEMBER);

        Assertions.assertEquals(id, payload.readInt());
        Assertions.assertEquals(state, payload.readUnsignedByte());
        Assertions.assertEquals(0, payload.size());
    }

    /**
     * Opens a room on a custom map.
     * @param host The client.
     * @param map The map.
     * @return The room's join code.
     */

    protected static String createRoom(Client host, CustomMap map) {
        String code = createRoom(host);

        sendRoomMap(host, map.number());
        assertRoomMap(host, map.number());

        return code;
    }

    /**
     * Joins a room as a client with custom maps.
     * @param joiner The client.
     * @param code The room's join code.
     * @param number The number of the map the room must have.
     * @param members The members already in and their states: id, state, id, state.
     */

    protected static void joinMapRoom(Client joiner, String code, int number, int... members) {
        joiner.send(PartyRequests.join(code, FAMILY));
        joiner.receiveParty(Opcodes.Party.INFO);
        assertRoomMap(joiner, number);

        for (int i = 0; i < members.length; i += 2) assertMember(joiner, members[i], members[i + 1]);

        joiner.receiveParty(Opcodes.Party.SLOTS);
    }

    /**
     * Puts maps on offer.
     * @param maps The maps.
     */

    protected static void publish(CustomMap... maps) {
        MapController.publish(List.of(maps));
    }
}
