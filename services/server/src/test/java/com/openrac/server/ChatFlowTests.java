package com.openrac.server;

import com.openrac.net.NetworkConstants;
import com.openrac.net.packets.DiscRegion;
import com.openrac.net.packets.Opcodes;
import com.openrac.net.packets.Packets;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutgoingPacket;
import com.openrac.net.packets.out.ChatPacket;
import com.openrac.net.packets.out.HelloPacket;
import com.openrac.net.packets.out.PartyPacket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Exercises both chat encodings through the framed game pipeline.
 */

@DisplayName("Chat Flow Tests")
class ChatFlowTests {
    private final List<Client> clients = new ArrayList<>();

    /**
     * Closes every client the test opened.
     */

    @AfterEach
    void finish() {
        for (Client client : clients) client.channel.finishAndReleaseAll();
    }

    /**
     * Builds a CARD packet for an unknown platform.
     * @param label Build target label.
     * @param visible Whether other players may see the card.
     * @return The packet.
     */

    private OutgoingPacket card(String label, int visible) {
        return card(label, visible, "none");
    }

    /**
     * @param label The system name.
     * @param visible The public visibility byte.
     * @param mods The client's reported mod state.
     * @return The complete card.
     */

    private OutgoingPacket card(String label, int visible, String mods) {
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

    private Client hello() {
        Client client = new Client();
        clients.add(client);
        client.send(new HelloPacket("1", "Player", NetworkConstants.CLIENT_CHAT));
        client.id = client.receive(Packets.HELLO).readInt();
        InputBuffer offer = client.receive(Packets.UDP);
        offer.readLong();
        offer.readInt();
        offer.readUnsignedByte();
        offer.readLong();
        Assertions.assertEquals(NetworkConstants.OFFER_CHAT, offer.readUnsignedByte());
        return client;
    }

    /**
     * Connects a client and has it join the lobby with a visible card.
     * @return The client, after its first roster.
     */

    private Client join() {
        Client client = hello();
        client.send(card("FreeBSD", 0));
        InputBuffer roster = client.receive(Packets.ROSTER);
        Assertions.assertEquals(0, roster.readInt());
        int count = roster.readUnsignedByte();
        Assertions.assertEquals(Math.min(clients.size(), 32), count);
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
     * Builds a CHAT2 packet with a fixed message number.
     * @param channel Lobby, party or team.
     * @param format Text or quick message.
     * @param bytes The message body.
     * @return The packet.
     */

    private OutgoingPacket chat(int channel, int format, byte[] bytes) {
        OutgoingPacket packet = new OutgoingPacket(Packets.CHAT2.ordinal());
        packet.writeUnsignedByte(channel);
        packet.writeUnsignedByte(format);
        packet.writeInt(123);
        packet.writeBytes(bytes);
        return packet;
    }

    /**
     * Connects a client with explicit capabilities and disc.
     * @param flags HELLO capability bits.
     * @param region Disc the client claims.
     * @return The client, after its greeting.
     */

    private Client gameClient(int flags, DiscRegion region) {
        Client player = new Client();
        clients.add(player);
        HelloPacket hello = new HelloPacket("rac3-online-1", "Player", flags, 1, "12345678", region, 8);
        hello.writeString("none");
        player.send(hello);
        player.readGreeting();
        return player;
    }

    private Client named() {
        return named(0);
    }

    private Client named(int expected) {
        Client client = new Client();
        clients.add(client);
        HelloPacket hello = new HelloPacket("1", "Player", NetworkConstants.CLIENT_CHAT | NetworkConstants.CLIENT_EXTENDED, 1, "", DiscRegion.PAL, 8);
        hello.writeString("none");
        hello.writeInt(NetworkConstants.EXT_FILTERS | NetworkConstants.EXT_ROOMS | NetworkConstants.EXT_INVITES);
        client.send(hello);
        Assertions.assertEquals(1 | 2 | 16 | 32, client.readGreeting().readUnsignedByte());
        client.send(card("FreeBSD", 1));
        InputBuffer list = client.receive(Packets.ROOMS);
        Assertions.assertEquals(0, list.readUnsignedByte());
        Assertions.assertEquals(expected, list.readUnsignedByte());
        Assertions.assertEquals(14, list.readUnsignedByte());
        Assertions.assertEquals("Cities", list.readString());
        roster(client);
        return client;
    }

    private void roster(Client client) {
        InputBuffer roster = client.receive(Packets.ROSTER);
        roster.readInt();
        int size = roster.readUnsignedByte();
        InputBuffer roles = client.receiveParty(Opcodes.Party.ROLES);
        int count = roles.readUnsignedByte();
        Assertions.assertEquals(Math.min(32, size), count);
        boolean self = false;
        for (int i = 0; i < count; i++) {
            if (roles.readInt() == client.id) self = true;
            roles.readUnsignedShort();
            roles.readString();
        }
        Assertions.assertTrue(self);
        Assertions.assertEquals(0, roles.size());
    }

    private void move(Client client, int index) {
        OutgoingPacket request = new OutgoingPacket(26, 0);
        request.writeUnsignedByte(index);
        client.send(request);
        InputBuffer list = client.receive(Packets.ROOMS);
        Assertions.assertEquals(0, list.readUnsignedByte());
        Assertions.assertEquals(index, list.readUnsignedByte());
        roster(client);
    }

    private OutgoingPacket whisper(int id) {
        OutgoingPacket line = new OutgoingPacket(27);
        line.writeInt(id);
        line.writeInt(1234);
        line.writeBytes("Hello".getBytes(StandardCharsets.UTF_8));
        return line;
    }

    @Test
    @DisplayName("The next arrival goes to the first free room and cannot join a full room")
    void testNamedCapacity() {
        for (int i = 0; i < 64; i++) named();
        Client next = named(1);
        OutgoingPacket join = new OutgoingPacket(26, 0);
        join.writeUnsignedByte(0);
        next.send(join);
        Assertions.assertEquals(3, next.receive(Packets.ROOMS).readUnsignedByte());
        next.assertSilent();
    }

    @Test
    @DisplayName("Only new members get room history and counts coalesce")
    void testRoomHistory() {
        Client first = named();
        move(first, 8);
        first.send(chat(0, 0, "Hello".getBytes(StandardCharsets.UTF_8)));
        first.receiveParty(Opcodes.Party.EVIDENCE);
        first.receive(Packets.CHAT2);
        move(first, 2);
        Client second = named();
        second.assertSilent();
        move(second, 8);
        second.receiveParty(Opcodes.Party.EVIDENCE);
        InputBuffer replay = second.receive(Packets.ROOMS);
        Assertions.assertEquals(2, replay.readUnsignedByte());
        Assertions.assertEquals(8, replay.readUnsignedByte());
        Assertions.assertEquals(first.id, replay.readInt());
        long now = com.openrac.utils.Clock.now();
        com.openrac.server.chat.LobbyRooms.sweep(now);
        Assertions.assertEquals(1, first.receive(Packets.ROOMS).readUnsignedByte());
        com.openrac.server.chat.LobbyRooms.sweep(now + 1);
        first.assertSilent();
    }

    @Test
    @DisplayName("A new key can send quick messages but cannot whisper")
    void testQuickOnly() {
        Client sender = named();
        Client receiver = named();
        roster(sender);
        SessionRegistry.get(sender.id).identify("Player", "e".repeat(64), "d".repeat(64), 12);
        sender.send(whisper(receiver.id));
        Assertions.assertEquals(0, sender.receive(Packets.WHISPER).readUnsignedByte());
        receiver.assertSilent();
        move(sender, 9);
        roster(receiver);
        sender.send(chat(0, 1, new byte[]{1}));
        sender.receiveParty(Opcodes.Party.EVIDENCE);
        Assertions.assertEquals(sender.id, sender.receive(Packets.CHAT2).readInt());
    }

    @Test
    @DisplayName("Private receipts cross rooms, blocks work both ways and missing peers answer")
    void testWhisper() {
        Client first = named();
        Client second = named();
        roster(first);
        move(second, 3);
        roster(first);
        first.send(whisper(second.id));
        InputBuffer receipt = second.receiveParty(Opcodes.Party.EVIDENCE);
        Assertions.assertEquals(first.id, receipt.readInt());
        Assertions.assertEquals(1234, receipt.readInt());
        OutgoingPacket references = new OutgoingPacket(1);
        references.writeBytes(receipt.readRemainingBytes());
        Assertions.assertEquals(1, SessionRegistry.get(second.id).reports.match(first.id,
                new InputBuffer(references.toByteArray()), com.openrac.utils.Clock.now()).size());
        Assertions.assertArrayEquals(first.receive(Packets.WHISPER).readRemainingBytes(), second.receive(Packets.WHISPER).readRemainingBytes());
        OutgoingPacket block = new OutgoingPacket(26, 1);
        block.writeUnsignedByte(1);
        block.writeLong(-first.id);
        second.send(block);
        first.send(whisper(second.id));
        second.send(whisper(first.id));
        Assertions.assertEquals(0, first.receive(Packets.WHISPER).readUnsignedByte());
        Assertions.assertEquals(0, second.receive(Packets.WHISPER).readUnsignedByte());
        first.send(whisper(Integer.MAX_VALUE));
        Assertions.assertEquals(0, first.receive(Packets.WHISPER).readUnsignedByte());
        second.assertSilent();
    }

    @Nested
    @DisplayName("Lobby Tests")
    class LobbyTests {

        @Test
        @DisplayName("Legacy viewers keep a bounded window and hear the same public chat")
        public void testLobbyOverflow() {
            Assertions.assertEquals(64, NetworkConstants.CLIENT_CHAT);
            Assertions.assertEquals(17, Packets.CHAT2.ordinal());
            Assertions.assertEquals(18, Packets.CARD.ordinal());
            Assertions.assertEquals(19, Packets.ROSTER.ordinal());
            Client first = join();
            Assertions.assertEquals("FreeBSD", SessionRegistry.get(first.id).card().label());
            for (int i = 1; i < 32; i++) {
                join();
                first.receive(Packets.ROSTER);
            }

            Client overflow = join();
            first.receive(Packets.ROSTER);
            overflow.send(chat(0, 1, new byte[]{7}));
            overflow.receive(Packets.ROSTER);
            InputBuffer echo = overflow.receive(Packets.CHAT2);
            Assertions.assertEquals(overflow.id, echo.readInt());
            Assertions.assertEquals(0, echo.readUnsignedByte());
            Assertions.assertEquals(1, echo.readUnsignedByte());
            Assertions.assertEquals(123, echo.readInt());
            Assertions.assertArrayEquals(new byte[]{7}, echo.readRemainingBytes());
            first.receive(Packets.ROSTER);
            Assertions.assertEquals(overflow.id, first.receive(Packets.CHAT2).readInt());
        }

        @Test
        @DisplayName("Only clients that opted into chat receive city rosters and messages")
        public void testSubscribers() {
            Client both = gameClient(126, DiscRegion.PAL);
            Client discovery = gameClient(62, DiscRegion.PAL);
            Client chatOnly = gameClient(94, DiscRegion.NTSC_U);
            Client legacy = new Client();
            clients.add(legacy);
            legacy.hello("Guest");

            both.send(card("FreeBSD", 0));
            both.receive(Packets.ROSTER);
            chatOnly.assertSilent();
            chatOnly.send(card("FreeBSD", 1));
            both.receive(Packets.ROSTER);
            chatOnly.receive(Packets.ROSTER);
            both.send(chat(0, 1, new byte[]{4}));
            Assertions.assertEquals(both.id, chatOnly.receive(Packets.CHAT2).readInt());
            Assertions.assertEquals(both.id, both.receive(Packets.CHAT2).readInt());
            discovery.assertSilent();
            legacy.assertSilent();
        }

        @Test
        @DisplayName("Messages reach the right audience and legacy clients get translated text")
        public void testAudience() {
            Client host = join();
            Client city = join();
            host.receive(Packets.ROSTER);
            String code = host.create();
            host.receive(Packets.ROSTER);
            city.receive(Packets.ROSTER);

            Client legacy = new Client();
            clients.add(legacy);
            legacy.hello("Guest");
            legacy.join(code, 2);
            host.receiveParty(Opcodes.Party.JOINED);
            host.receive(Packets.ROSTER);
            byte[] body = "N1234 żółty".getBytes(StandardCharsets.UTF_8);
            host.send(chat(1, 0, body));
            Assertions.assertEquals(host.id, host.receive(Packets.CHAT2).readInt());
            Assertions.assertEquals(host.id, legacy.receive(Packets.CHAT).readInt());

            legacy.send(new ChatPacket("ok"));
            Assertions.assertEquals(legacy.id, host.receive(Packets.CHAT2).readInt());
            legacy.receive(Packets.CHAT);
            host.send(chat(0, 0, body));
            host.send(chat(2, 0, body));
            city.assertSilent();
            legacy.assertSilent();
            host.assertSilent();

            host.send(new PartyPacket(Opcodes.Party.LEAVE));
            city.receive(Packets.ROSTER);
            host.receive(Packets.ROSTER);
            city.send(chat(0, 0, body));
            Assertions.assertEquals(city.id, host.receive(Packets.CHAT2).readInt());
        }
    }

    @Nested
    @DisplayName("Validation Tests")
    class ValidationTests {

        @Test
        @DisplayName("The size limit counts UTF-8 bytes")
        public void testWireLimit() {
            Client client = join();
            byte[] body = "ż".repeat(64).getBytes(StandardCharsets.UTF_8);
            client.send(chat(0, 0, body));
            InputBuffer echo = client.receive(Packets.CHAT2);
            Assertions.assertEquals(client.id, echo.readInt());
            echo.readUnsignedByte();
            echo.readUnsignedByte();
            echo.readInt();
            Assertions.assertArrayEquals(body, echo.readRemainingBytes());

            client.send(chat(0, 0, ("ż".repeat(64) + "a").getBytes(StandardCharsets.UTF_8)));
            Assertions.assertFalse(client.channel.isActive());
        }

        @Test
        @DisplayName("A malformed message or wrong format closes the connection")
        public void testMalformed() {
            for (byte[] invalid : List.of(new byte[]{(byte) 0xc0, (byte) 0xaf}, new byte[]{0, 65}, new byte[0],
                    "\u00a0\u3164\u0301".getBytes(StandardCharsets.UTF_8), "x\u202ey".getBytes(StandardCharsets.UTF_8),
                    " ".getBytes(StandardCharsets.UTF_8), "x".repeat(129).getBytes(StandardCharsets.UTF_8))) {
                Client client = hello();
                client.send(card("OS", 1));
                client.receive(Packets.ROSTER);
                client.send(chat(0, 0, invalid));
                Assertions.assertFalse(client.channel.isActive());
            }
            Client client = hello();
            client.send(card("OS", 1));
            client.send(chat(0, 1, new byte[]{8}));
            Assertions.assertFalse(client.channel.isActive());
        }

        @Test
        @DisplayName("Public and hidden cards declaring mods get a clear refusal before publication")
        public void testModdedCard() {
            for (String mods : List.of("", "NONE", "example", "x".repeat(512))) {
                for (int visibility = 0; visibility < 2; ++visibility) {
                    Client client = hello();
                    client.send(card("OS", visibility, mods));
                    InputBuffer reply = client.receive(Packets.ERROR);
                    Assertions.assertEquals(Opcodes.Error.MODS.ordinal(), reply.readUnsignedByte());
                    Assertions.assertEquals("Turn off mods to play online.", reply.readString());
                    Assertions.assertEquals(0, reply.size());
                    Assertions.assertFalse(client.channel.isActive());
                }
            }
        }

        @Test
        @DisplayName("An invalid card closes the connection")
        public void testInvalidCards() {
            for (String label : List.of("", "line\nbreak", "ą", "12345678901234567")) {
                Client client = hello();
                client.send(card(label, 1));
                Assertions.assertFalse(client.channel.isActive());
            }
        }
    }
}
