package com.openrac.server.controllers;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;

import com.openrac.common.net.packets.Opcodes;
import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.hello.DiscRegion;
import com.openrac.common.net.packets.out.HelloPacket;
import com.openrac.common.system.constants.CapabilityConstants;
import com.openrac.server.Client;
import com.openrac.server.ClientTestCase;
import com.openrac.server.system.constants.ChatConstants;

import java.nio.charset.StandardCharsets;

/**
 * Plays the public rooms and their chat over the wire, as clients with and without named rooms.
 */

public abstract class ChatTestCase extends ClientTestCase {
    /**
     * Keeps what this test said out of the rooms of the next.
     */

    @AfterEach
    void forgetLines() {
        LobbyController.expireLines(Long.MAX_VALUE);
    }

    /**
     * Builds a CARD packet for an unknown platform.
     * @param label Build target label.
     * @param visible Whether other players may see the card.
     * @return The packet.
     */

    protected static OutgoingPacket createCard(String label, int visible) {
        return createCard(label, visible, "none");
    }

    /**
     * @param label The system name.
     * @param visible The public visibility byte.
     * @param mods The client's reported mod state.
     * @return The complete card.
     */

    protected static OutgoingPacket createCard(String label, int visible, String mods) {
        OutgoingPacket card = new OutgoingPacket(Packets.CARD.ordinal());

        card.writeUnsignedByte(4);
        card.writeString(label);
        card.writeUnsignedByte(3);
        card.writeString("1.0");
        card.writeString("12345678");
        card.writeUnsignedByte(0);
        card.writeString(mods);
        card.writeUnsignedByte(visible);

        return card;
    }

    /**
     * Connects a chat-capable client and checks the chat offer.
     * @return The connected client.
     */

    protected Client connectChat() {
        Client client = open();

        client.send(new HelloPacket("1", "Player", CapabilityConstants.CLIENT_CHAT));
        client.id = client.receive(Packets.HELLO).readInt();

        InputBuffer offer = client.receive(Packets.UDP);

        offer.readLong();
        offer.readInt();
        offer.readUnsignedByte();
        offer.readLong();
        Assertions.assertEquals(CapabilityConstants.OFFER_CHAT, offer.readUnsignedByte());

        return client;
    }

    /**
     * Connects a client and has it join the lobby with a visible card.
     * @return The client, after its first roster.
     */

    protected Client joinLobby() {
        Client client = connectChat();

        client.send(createCard("FreeBSD", 0));

        InputBuffer roster = client.receive(Packets.ROSTER);

        Assertions.assertEquals(0, roster.readInt());

        int count = roster.readUnsignedByte();

        Assertions.assertEquals(Math.min(clients.size(), ChatConstants.LEGACY_ROSTER), count);

        for (int i = 0; i < count; i++) {
            roster.readInt();
            Assertions.assertEquals("Player", roster.readString());
            roster.readLong();
            Assertions.assertEquals(255, roster.readUnsignedByte());
            Assertions.assertEquals(1, roster.readUnsignedByte());
        }

        Assertions.assertEquals(0, roster.readUnsignedByte());
        Assertions.assertEquals(0, roster.size());

        return client;
    }

    /**
     * Connects a client with explicit capabilities and disc.
     * @param flags HELLO capability bits.
     * @param region Disc the client claims.
     * @return The client, after its greeting.
     */

    protected Client connectGame(int flags, DiscRegion region) {
        Client player = open();
        HelloPacket hello = new HelloPacket("rac3-online-1", "Player", flags, 1, "12345678", region, 8);

        hello.writeString("none");
        player.send(hello);
        player.readGreeting();

        return player;
    }

    /**
     * Connects a client that knows named rooms, into the first one.
     * @return The client, after its first roster.
     */

    protected Client enterRoom() {
        return enterRoom(0);
    }

    /**
     * Connects a client that knows named rooms.
     * @param expected The room it has to come into.
     * @return The client, after its first roster.
     */

    protected Client enterRoom(int expected) {
        return enterRoom("1", expected, 14, "Cities");
    }

    /**
     * Connects a client of one game that knows named rooms.
     * @param version What its game calls itself.
     * @param expected The room it has to come into.
     * @param rooms How many rooms its game has.
     * @param name The first room's name.
     * @return The client, after its first roster.
     */

    protected Client enterRoom(String version, int expected, int rooms, String name) {
        Client client = open();

        HelloPacket hello = new HelloPacket(version, "Player", CapabilityConstants.CLIENT_CHAT | CapabilityConstants.CLIENT_EXTENDED, 1, "", DiscRegion.PAL, 8);

        hello.writeString("none");
        hello.writeInt(CapabilityConstants.EXT_FILTERS | CapabilityConstants.EXT_ROOMS | CapabilityConstants.EXT_INVITES);
        client.send(hello);
        int offer = CapabilityConstants.OFFER_CHAT | CapabilityConstants.OFFER_FILTERS | CapabilityConstants.OFFER_ROOMS | CapabilityConstants.OFFER_INVITES;

        Assertions.assertEquals(offer, client.readGreeting().readUnsignedByte());
        client.send(createCard("FreeBSD", 1));

        InputBuffer list = client.receive(Packets.ROOMS);

        Assertions.assertEquals(0, list.readUnsignedByte());
        Assertions.assertEquals(expected, list.readUnsignedByte());
        Assertions.assertEquals(rooms, list.readUnsignedByte());
        Assertions.assertEquals(name, list.readString());

        readRoster(client);

        return client;
    }

    /**
     * Reads a roster and the roles that follow it for clients with named rooms.
     * @param client The client, which has to find itself in them.
     */

    protected static void readRoster(Client client) {
        InputBuffer roster = client.receive(Packets.ROSTER);

        roster.readInt();

        int size = roster.readUnsignedByte();
        InputBuffer roles = client.receiveParty(Opcodes.Party.ROLES);
        int count = roles.readUnsignedByte();
        boolean self = false;

        Assertions.assertEquals(Math.min(ChatConstants.LEGACY_ROSTER, size), count);

        for (int i = 0; i < count; i++) {
            // Its own row tells a client what it may do.
            if (roles.readInt() == client.id) self = true;

            roles.readUnsignedShort();
            roles.readString();
        }

        Assertions.assertTrue(self);
        Assertions.assertEquals(0, roles.size());
    }

    /**
     * Moves a client to another room and reads what it is told.
     * @param client The client.
     * @param index The room.
     */

    protected static void changeRoom(Client client, int index) {
        OutgoingPacket request = new OutgoingPacket(Packets.ROOMS.ordinal(), Opcodes.RoomRequest.SWITCH.ordinal());

        request.writeUnsignedByte(index);
        client.send(request);

        InputBuffer list = client.receive(Packets.ROOMS);

        Assertions.assertEquals(0, list.readUnsignedByte());
        Assertions.assertEquals(index, list.readUnsignedByte());

        readRoster(client);
    }

    /**
     * Builds a CHAT2 packet with a fixed message number.
     * @param channel Lobby, party or team.
     * @param format Text or quick message.
     * @param bytes The message body.
     * @return The packet.
     */

    protected static OutgoingPacket createChat(int channel, int format, byte[] bytes) {
        OutgoingPacket packet = new OutgoingPacket(Packets.CHAT2.ordinal());

        packet.writeUnsignedByte(channel);
        packet.writeUnsignedByte(format);
        packet.writeInt(123);
        packet.writeBytes(bytes);

        return packet;
    }

    /**
     * @param id The session to whisper to.
     * @return A WHISPER with a fixed message number.
     */

    protected static OutgoingPacket createWhisper(int id) {
        OutgoingPacket line = new OutgoingPacket(Packets.WHISPER.ordinal());

        line.writeInt(id);
        line.writeInt(1234);
        line.writeBytes("Hello".getBytes(StandardCharsets.UTF_8));

        return line;
    }
}
