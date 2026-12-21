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
        OutgoingPacket card = new OutgoingPacket(Packets.CARD.ordinal());
        card.writeUnsignedByte(4);
        card.writeString(label);
        card.writeUnsignedByte(3);
        card.writeString("1.0");
        card.writeString("12345678");
        card.writeUnsignedByte(0);
        card.writeString("none");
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
        Assertions.assertEquals((clients.size() - 1) % 32 + 1, count);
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

    @Nested
    @DisplayName("Lobby Tests")
    class LobbyTests {

        @Test
        @DisplayName("A 33rd player opens a second lobby room and hears nothing from the first")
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
            first.assertSilent();
            overflow.send(chat(0, 1, new byte[]{7}));
            InputBuffer echo = overflow.receive(Packets.CHAT2);
            Assertions.assertEquals(overflow.id, echo.readInt());
            Assertions.assertEquals(0, echo.readUnsignedByte());
            Assertions.assertEquals(1, echo.readUnsignedByte());
            Assertions.assertEquals(123, echo.readInt());
            Assertions.assertArrayEquals(new byte[]{7}, echo.readRemainingBytes());
            first.assertSilent();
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
