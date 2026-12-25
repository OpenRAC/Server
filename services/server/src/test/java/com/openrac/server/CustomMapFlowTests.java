package com.openrac.server;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.out.AccountPacket;
import com.openrac.common.net.packets.out.HelloPacket;
import com.openrac.common.net.packets.out.MapsPacket;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.net.packets.out.TimePacket;
import com.openrac.common.system.Environment;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.RoomConstants;
import com.openrac.server.controllers.MapController;
import com.openrac.server.game.maps.MapFiles;
import com.openrac.server.game.maps.MapSiteServer;
import com.openrac.server.system.constants.MapConstants;
import com.openrac.server.worker.MapWorker;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Plays a custom map from the file in the owner's folder to the joiner's download, over real
 * sockets with TLS.
 */

@DisplayName("Custom Map Flow Tests")
class CustomMapFlowTests extends LinkedServerTestCase {
    private static final String GAME = "rac3-60-1";
    private static final int SIZE = 3_000_000;

    @TempDir
    Path maps;

    /**
     * Connects over TLS, which downloads need.
     * @throws Exception When a certificate cannot be read.
     */

    @BeforeEach
    void setup() throws Exception {
        trustListeners();
    }

    /**
     * Turns custom maps off again.
     */

    @AfterEach
    void closeMaps() {
        MapController.close();
    }

    /**
     * Connects a guest, who logs in where the server wants it.
     * @param digit What its install id repeats.
     * @param extensions What it asks for in HELLO.
     * @return The client. Its offer comes next, unless the server has a password.
     */

    private SocketClient connectGuest(String digit, int extensions) {
        SocketClient client = connect(gamePort);
        HelloPacket hello = new HelloPacket("rac3-online-1", "Tester", 254, 1, "test", DiscRegion.PAL, 8);

        hello.writeString("none");
        hello.writeInt(extensions);
        client.send(hello);
        client.receive(Packets.HELLO);

        InputBuffer offer = client.receive(Packets.UDP);

        offer.readLong();
        offer.readInt();

        // Without accounts the greeting is all.
        if ((offer.readUnsignedByte() & CapabilityConstants.FEATURE_KEYS) == 0) return client;

        client.send(new AccountPacket(Opcodes.Account.BEGIN));
        client.receive(Packets.ACCOUNT);

        AccountPacket guest = new AccountPacket(Opcodes.Account.GUEST, "Tester");

        guest.writeString(digit.repeat(64));
        client.send(guest);
        Assertions.assertEquals(Opcodes.Account.LOGGED_IN, Opcodes.Account.get(client.receive(Packets.ACCOUNT).readUnsignedByte()));

        return client;
    }

    /**
     * Reads an offer of one map.
     * @param client The client.
     * @return The ticket and the file's SHA-256, as a GET starts.
     */

    private static byte[][] readOffer(SocketClient client) {
        InputBuffer offer = receive(client, Opcodes.Maps.OFFER);
        byte[][] values = {new byte[16], new byte[32]};

        offer.buffer().get(values[0]);
        Assertions.assertEquals(1, offer.readUnsignedByte());
        Assertions.assertEquals(1, offer.readUnsignedShort());
        offer.buffer().get(values[1]);

        return values;
    }

    /**
     * @param client A client.
     * @param expected The maps opcode expected next.
     * @return The payload after the opcode.
     */

    private static InputBuffer receive(SocketClient client, Opcodes.Maps expected) {
        InputBuffer payload = client.receive(Packets.MAPS);

        Assertions.assertEquals(expected, Opcodes.Maps.get(payload.readUnsignedByte()));

        return payload;
    }

    /**
     * Reads party notices up to one of a kind.
     * @param client A client.
     * @param expected The kind.
     * @return The payload after the opcode.
     */

    private static InputBuffer await(SocketClient client, Opcodes.Party expected) {
        // The roster and the slots have tests of their own.
        while (true) {
            InputBuffer payload = client.receive(Packets.PARTY);

            if (payload.readUnsignedByte() == expected.ordinal()) return payload;
        }
    }

    /**
     * Downloads a file on a connection of its own.
     * @param values The ticket and the SHA-256.
     * @param offset The first byte wanted.
     * @param size How many bytes to read before the connection is dropped.
     * @return The bytes.
     */

    private byte[] download(byte[][] values, int offset, int size) {
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        MapsPacket get = new MapsPacket(Opcodes.Maps.GET);

        get.writeBytes(values[0]);
        get.writeBytes(values[1]);
        get.writeInt(offset);

        try (SocketClient client = connect(gamePort)) {
            client.send(get);

            while (file.size() < size) {
                InputBuffer data = receive(client, Opcodes.Maps.DATA);

                Assertions.assertEquals(offset + file.size(), data.readInt());
                file.writeBytes(data.readRemainingBytes());
            }
        }

        return file.toByteArray();
    }

    @Test
    @DisplayName("A file in the folder is offered, picked, downloaded in two parts and reported")
    void testFlow() throws Exception {
        byte[] content = MapFiles.create(44, "Real Docks", SIZE);

        Files.write(maps.resolve("docks.openrac-map"), content);

        try (MapWorker worker = new MapWorker(maps, MapSiteServer.createFetcher(1), MapConstants.SITE_KEY)) {
            worker.look();
            worker.look();

            SocketClient host = connectGuest("a", CapabilityConstants.EXT_MAPS);
            SocketClient member = connectGuest("b", CapabilityConstants.EXT_MAPS);

            readOffer(host);

            byte[][] values = readOffer(member);

            Assertions.assertArrayEquals(MapFiles.digest(content), values[1]);
            host.send(PartyRequests.create("Room", GAME));

            String code = await(host, Opcodes.Party.INFO).readString();
            MapsPacket choice = new MapsPacket(Opcodes.Maps.ROOM_MAP);

            choice.writeShort((short) 1);
            host.send(choice);
            awaitMaps(host, Opcodes.Maps.ROOM_MAP);

            member.send(PartyRequests.join(code, GAME));
            await(member, Opcodes.Party.INFO);

            InputBuffer room = receive(member, Opcodes.Maps.ROOM_MAP);

            room.readInt();
            Assertions.assertEquals(1, room.readUnsignedShort());
            receive(member, Opcodes.Maps.MEMBER);

            // The first connection breaks half way.
            byte[] first = download(values, 0, 1_000_000);
            byte[] rest = download(values, first.length, content.length - first.length);
            ByteArrayOutputStream file = new ByteArrayOutputStream();

            file.writeBytes(first);
            file.writeBytes(rest);
            Assertions.assertArrayEquals(content, file.toByteArray());

            MapsPacket ready = new MapsPacket(Opcodes.Maps.PROGRESS);

            ready.writeShort((short) 1);
            ready.writeUnsignedByte(200);
            member.send(ready);

            InputBuffer news = awaitMaps(host, Opcodes.Maps.MEMBER);

            news.readInt();
            Assertions.assertEquals(200, news.readUnsignedByte());
            host.send(new PartyPacket(Opcodes.Party.LEAVE));
            member.send(new PartyPacket(Opcodes.Party.LEAVE));
        }
    }

    @Test
    @DisplayName("The offer comes once, after the server's password where it has one")
    void testPassword() {
        MapController.publish(List.of(MapFiles.createMap(1, 44, "Real Docks", 100)));

        String password = Environment.getString("SERVER_PASSWORD", "");
        SocketClient client = connectGuest("c", CapabilityConstants.EXT_MAPS | CapabilityConstants.EXT_FILTERS);
        PartyPacket unlock = new PartyPacket(Opcodes.Party.CHANNEL2);

        // An open server offers its maps with the login.
        if (password.isEmpty()) readOffer(client);

        unlock.writeUnsignedByte(RoomConstants.POLICY_VERSION);
        unlock.writeString(password);
        client.send(unlock);
        Assertions.assertEquals(0, await(client, Opcodes.Party.CHANNEL2).readUnsignedByte());

        // A locked one waits for the right answer.
        if (!password.isEmpty()) readOffer(client);

        client.send(new TimePacket(1));
        client.receive(Packets.TIME);
    }

    /**
     * Reads packets up to a maps packet, past the room's other notices.
     * @param client A client.
     * @param expected The maps opcode it must have.
     * @return The payload after the opcode.
     */

    private static InputBuffer awaitMaps(SocketClient client, Opcodes.Maps expected) {
        // The room's other notices have tests of their own.
        while (true) {
            InputBuffer payload = client.receiveAny();

            if (payload.readUnsignedByte() != Packets.MAPS.ordinal()) continue;

            Assertions.assertEquals(expected, Opcodes.Maps.get(payload.readUnsignedByte()));
            return payload;
        }
    }
}
