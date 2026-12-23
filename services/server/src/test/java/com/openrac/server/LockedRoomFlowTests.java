package com.openrac.server;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.out.AccountPacket;
import com.openrac.common.net.packets.out.HelloPacket;
import com.openrac.common.net.packets.out.PartyPacket;
import com.openrac.common.system.Environment;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.common.system.constants.RoomConstants;
import com.openrac.server.controllers.PartyController;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.UUID;

/**
 * Plays a room with a password over real sockets: TLS, framing, negotiation, guest logins and the
 * password check that runs beside the event loop.
 */

@DisplayName("Locked Room Flow Tests")
class LockedRoomFlowTests extends LinkedServerTestCase {
    private final String roomPassword = createPassword();
    private final String incorrectPassword = createPassword();

    /**
     * Connects over TLS, which passwords need.
     * @throws Exception When a certificate cannot be read.
     */

    @BeforeEach
    void setup() throws Exception {
        trustListeners();
    }

    /**
     * @return A password no other run uses.
     */

    private static String createPassword() {
        return UUID.randomUUID().toString().substring(0, 24);
    }

    /**
     * @param opcode The room request.
     * @return The request, naming the policy version, the game and one player.
     */

    private static PartyPacket createRequest(Opcodes.Party opcode) {
        PartyPacket packet = new PartyPacket(opcode);

        packet.writeUnsignedByte(RoomConstants.POLICY_VERSION);
        packet.writeString("rac3-60-1");
        packet.writeUnsignedByte(1);

        return packet;
    }

    /**
     * Connects a guest whose client has room filters, past the channel's password if it has one.
     * @param digit What its install id repeats.
     * @return The connected client.
     */

    private SocketClient connectGuest(String digit) {
        SocketClient client = connect(gamePort);
        HelloPacket hello = new HelloPacket("rac3-online-1", "Tester", 254, 1, "test", DiscRegion.PAL, 8);

        hello.writeString("none");
        hello.writeInt(CapabilityConstants.EXT_FILTERS);
        client.send(hello);
        client.receive(Packets.HELLO);

        String channel = Environment.getString("SERVER_PASSWORD", "");

        // Servers with accounts want a login first.
        if ((readOffer(client, !channel.isEmpty()) & CapabilityConstants.FEATURE_KEYS) != 0) login(client, digit);

        // Nothing is listed before the channel's password.
        if (!channel.isEmpty()) {
            client.send(createRequest(Opcodes.Party.LIST2));
            Assertions.assertEquals(Opcodes.Error.PARTY_NOT_FOUND, client.receiveError());
            enterChannel(client, incorrectPassword, Opcodes.Error.ROOM_PASSWORD.ordinal() + 1);
        }

        enterChannel(client, channel, 0);

        return client;
    }

    /**
     * Reads the UDP offer and checks the capabilities at its end.
     * @param client The client that said hello.
     * @param locked Whether the channel has a password.
     * @return The server's features.
     */

    private static int readOffer(SocketClient client, boolean locked) {
        InputBuffer offer = client.receive(Packets.UDP);

        offer.readLong();
        offer.readInt();

        int features = offer.readUnsignedByte();

        offer.readLong();
        offer.readString();

        int expected = CapabilityConstants.OFFER_CHAT | CapabilityConstants.OFFER_FILTERS;

        Assertions.assertEquals(locked ? expected | CapabilityConstants.OFFER_LOCKED : expected, offer.readUnsignedByte());

        return features;
    }

    /**
     * Logs a client in as a guest.
     * @param client The client.
     * @param digit What its install id repeats.
     */

    private static void login(SocketClient client, String digit) {
        client.send(new AccountPacket(Opcodes.Account.BEGIN));
        Assertions.assertEquals(Opcodes.Account.CHALLENGE, Opcodes.Account.get(client.receive(Packets.ACCOUNT).readUnsignedByte()));

        AccountPacket guest = new AccountPacket(Opcodes.Account.GUEST, "Tester");

        guest.writeString(digit.repeat(64));
        client.send(guest);
        Assertions.assertEquals(Opcodes.Account.LOGGED_IN, Opcodes.Account.get(client.receive(Packets.ACCOUNT).readUnsignedByte()));
    }

    /**
     * Answers the channel's password prompt.
     * @param client The client.
     * @param password The password it sends.
     * @param result The result it must be told.
     */

    private static void enterChannel(SocketClient client, String password, int result) {
        PartyPacket request = new PartyPacket(Opcodes.Party.CHANNEL2);

        request.writeUnsignedByte(RoomConstants.POLICY_VERSION);
        request.writeString(password);
        client.send(request);

        InputBuffer answer = client.receive(Packets.PARTY);

        Assertions.assertEquals(Opcodes.Party.CHANNEL2.ordinal(), answer.readUnsignedByte());
        Assertions.assertEquals(result, answer.readUnsignedByte());
    }

    /**
     * Creates the locked room.
     * @param host Its host.
     * @return The room's join code.
     */

    private String createRoom(SocketClient host) {
        PartyPacket create = createRequest(Opcodes.Party.CREATE2);

        create.writeUnsignedByte(4);
        create.writeString("test");
        create.writeUnsignedByte(RoomConstants.LIST_VOICE);
        create.writeUnsignedByte(RoomConstants.PLATFORM_MASK);
        create.writeUnsignedByte(RoomConstants.INPUT_MASK);
        create.writeUnsignedByte(0);
        create.writeUnsignedByte(0);
        create.writeString(roomPassword);
        host.send(create);

        return readInfo(host);
    }

    /**
     * Asks to join a room.
     * @param client The client.
     * @param method How it found the room.
     * @param code The room's join code.
     * @param password The password it sends.
     */

    private static void requestJoin(SocketClient client, int method, String code, String password) {
        PartyPacket join = createRequest(Opcodes.Party.JOIN2);

        join.writeUnsignedByte(method);
        join.writeString(code);
        join.writeInt(0);
        join.writeString(password);
        client.send(join);
    }

    /**
     * Reads the reservation a right password gives and confirms it.
     * @param client The joining client.
     */

    private static void confirmSeat(SocketClient client) {
        InputBuffer reservation = client.receive(Packets.PARTY);

        Assertions.assertEquals(Opcodes.Party.RESERVED.ordinal(), reservation.readUnsignedByte());

        PartyPacket confirm = new PartyPacket(Opcodes.Party.RESERVED);

        confirm.writeUnsignedByte(RoomConstants.POLICY_VERSION);
        confirm.writeLong(reservation.readLong());
        client.send(confirm);
    }

    /**
     * @param client A client that just got into a room.
     * @return The join code in the room's INFO.
     */

    private static String readInfo(SocketClient client) {
        InputBuffer info = client.receive(Packets.PARTY);

        Assertions.assertEquals(Opcodes.Party.INFO.ordinal(), info.readUnsignedByte());

        return info.readString();
    }

    /**
     * Creates a locked room, fails to join it with a wrong password and joins it with the right one.
     * @throws InterruptedException If the wait for the room's end is interrupted.
     */

    private void joinWithPassword() throws InterruptedException {
        SocketClient host = connectGuest("a");
        SocketClient wrong = connectGuest("b");
        SocketClient guest = connectGuest("c");
        String code = createRoom(host);

        requestJoin(wrong, RoomConstants.JOIN_DIRECT, code, incorrectPassword);
        Assertions.assertEquals(Opcodes.Error.ROOM_PASSWORD, wrong.receiveError());

        requestJoin(guest, RoomConstants.JOIN_INVITE, code, roomPassword);
        confirmSeat(guest);
        Assertions.assertEquals(code, readInfo(guest));

        // The clients share an event loop, which must outlive both leaves.
        guest.send(new PartyPacket(Opcodes.Party.LEAVE));
        host.send(new PartyPacket(Opcodes.Party.LEAVE));
        for (int i = 0; i < 200 && PartyController.exists(code); i++) Thread.sleep(10);
        Assertions.assertFalse(PartyController.exists(code));
    }

    @Test
    @DisplayName("A locked room takes only the right password, and no log line shows one or an address")
    void testLockedRoom() throws InterruptedException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        PrintStream previous = System.out;

        try (PrintStream stream = new PrintStream(output)) {
            System.setOut(stream);
            joinWithPassword();
        } finally {
            System.setOut(previous);
        }

        String log = output.toString();

        Assertions.assertFalse(log.contains(roomPassword));
        Assertions.assertFalse(log.contains(incorrectPassword));
        Assertions.assertFalse(log.lines().filter(line -> line.contains("connection=") || line.contains("Session ")
                || line.contains("Connection ") || line.contains("Admission drop")).anyMatch(line -> line.contains("127.0.0.1")));
    }
}
