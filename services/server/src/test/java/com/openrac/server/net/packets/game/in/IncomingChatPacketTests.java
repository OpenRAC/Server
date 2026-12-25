package com.openrac.server.net.packets.game.in;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.values.ChatFormat;
import com.openrac.server.Client;
import com.openrac.server.controllers.ChatTestCase;
import com.openrac.server.game.chat.ChatMessage;

import java.nio.BufferUnderflowException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

/**
 * Checks which chat lines the server reads, as typed text and as phrases.
 */

@DisplayName("Incoming Chat Packet Tests")
class IncomingChatPacketTests extends ChatTestCase {
    private static final String LEGACY = "000568656c6c6f";
    private static final String TYPED = "000000007b68656c6c6f"; // The format, the line's number and its text.
    private static final String PHRASE = "010000007b07";

    /**
     * @param hex A payload in hexadecimal.
     * @return A buffer to read it from.
     */

    private static InputBuffer parse(String hex) {
        return new InputBuffer(HexFormat.of().parseHex(hex));
    }

    /**
     * @param text A typed line.
     * @return The line as the server reads it, or null when it is refused.
     */

    private static ChatMessage readText(String text) {
        return IncomingChatPacket.readText(new InputBuffer(text.getBytes(StandardCharsets.UTF_8)), 1);
    }

    @Test
    @DisplayName("Older lines, typed lines and phrases are read to their last byte")
    void testSamples() {
        InputBuffer legacy = parse(LEGACY);
        ChatMessage older = IncomingChatPacket.readLegacy(legacy);
        Assertions.assertEquals("hello", older.text());
        Assertions.assertEquals(0, older.id());
        Assertions.assertEquals(0, legacy.size());

        InputBuffer typed = parse(TYPED);
        ChatMessage line = IncomingChatPacket.readExtended(typed);
        Assertions.assertEquals(ChatFormat.TEXT, line.format());
        Assertions.assertEquals(123, line.id());
        Assertions.assertEquals("hello", line.text());
        Assertions.assertEquals(0, typed.size());

        InputBuffer phrase = parse(PHRASE);
        ChatMessage quick = IncomingChatPacket.readExtended(phrase);
        Assertions.assertEquals(ChatFormat.QUICK, quick.format());
        Assertions.assertArrayEquals(new byte[]{7}, quick.body());
        Assertions.assertNull(quick.text());
        Assertions.assertEquals(0, phrase.size());
    }

    @Test
    @DisplayName("A line cut inside its header, without a number or with bytes after it is refused")
    void testRefusedSamples() {
        // Every cut leaves the length or the number incomplete.
        for (int length = 0; length < 5; length++) {
            byte[] cut = Arrays.copyOf(HexFormat.of().parseHex(TYPED), length);
            Assertions.assertThrows(BufferUnderflowException.class, () -> IncomingChatPacket.readExtended(new InputBuffer(cut)));
            Assertions.assertThrows(BufferUnderflowException.class, () -> IncomingChatPacket.readLegacy(parse(LEGACY.substring(0, cut.length * 2))));
        }

        Assertions.assertNull(IncomingChatPacket.readLegacy(parse(LEGACY + "21")));
        Assertions.assertNull(IncomingChatPacket.readExtended(parse(PHRASE + "07")));
        Assertions.assertNull(IncomingChatPacket.readExtended(parse("000000000068656c6c6f")));
        Assertions.assertNull(IncomingChatPacket.readExtended(parse("020000007b07")));
    }

    @Test
    @DisplayName("Letters newer than this Java count as text, code points kept invisible do not")
    void testNewLetters() {
        // Both are unassigned in Java 25; the second is in the emoji block.
        for (String line : List.of("\u0378", Character.toString(0x1FAEA))) Assertions.assertNotNull(readText(line), line);

        for (int hidden : new int[]{0x2065, 0xFFF0, 0xFFF8, 0xE0000, 0xE0002, 0xE0080, 0xE01F0, 0xE0FFF})
            Assertions.assertNull(readText(Character.toString(hidden)), Integer.toHexString(hidden));
    }

    @Test
    @DisplayName("A letter carries up to four accents; a spacing mark, a space or a letter ends the count")
    void testMarks() {
        String four = "\u0301".repeat(4);
        for (String line : List.of("a" + four, "လျှော့", "a" + four + " " + four, "a" + four + "b" + four)) Assertions.assertNotNull(readText(line), line);

        // Five on one letter, also with a hidden code point between them.
        for (String line : List.of("a" + four + "\u0301", "a" + four + "\u2065\u0301")) Assertions.assertNull(readText(line), line);
    }

    @Test
    @DisplayName("The size limit counts UTF-8 bytes")
    void testWireLimit() {
        Client client = joinLobby();
        byte[] body = "ż".repeat(64).getBytes(StandardCharsets.UTF_8);
        client.send(createChat(0, 0, body));
        InputBuffer echo = client.receive(Packets.CHAT2);
        Assertions.assertEquals(client.id, echo.readInt());
        echo.readUnsignedByte();
        echo.readUnsignedByte();
        echo.readInt();
        Assertions.assertArrayEquals(body, echo.readRemainingBytes());

        client.send(createChat(0, 0, ("ż".repeat(64) + "a").getBytes(StandardCharsets.UTF_8)));
        Assertions.assertFalse(client.channel.isActive());
    }

    @Test
    @DisplayName("A malformed message or wrong format closes the connection")
    void testMalformed() {
        for (byte[] invalid : List.of(new byte[]{(byte) 0xc0, (byte) 0xaf}, new byte[]{0, 65}, new byte[0],
                "\u00a0\u3164\u0301".getBytes(StandardCharsets.UTF_8), "x\u202ey".getBytes(StandardCharsets.UTF_8),
                " ".getBytes(StandardCharsets.UTF_8), "x".repeat(129).getBytes(StandardCharsets.UTF_8))) {
            Client client = connectChat();
            client.send(createCard("OS", 1));
            client.receive(Packets.ROSTER);
            client.send(createChat(0, 0, invalid));
            Assertions.assertFalse(client.channel.isActive());
        }
        Client client = connectChat();
        client.send(createCard("OS", 1));
        client.send(createChat(0, 1, new byte[]{8}));
        Assertions.assertFalse(client.channel.isActive());
    }
}
