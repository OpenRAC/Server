package com.openrac.api.utils;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.OutputBuffer;

import java.nio.charset.StandardCharsets;

/**
 * Which relayed chat the live feed may show.
 */

@DisplayName("Chat text")
class ChatTextTests {
    private static final int LIMIT = 128;

    @Test
    @DisplayName("The live feed never shows a private message")
    void testWhisper() {
        OutgoingPacket echo = new OutgoingPacket(Packets.WHISPER.ordinal(), 1);
        echo.writeInt(3);
        echo.writeString("Sender");
        echo.writeLong(4);
        echo.writeInt(5);
        echo.writeInt(6);
        echo.writeBytes("Hello".getBytes(StandardCharsets.UTF_8));
        Assertions.assertNull(ChatText.read(new InputBuffer(echo.toByteArray()), LIMIT));
    }

    @Test
    @DisplayName("Text counts UTF-8 bytes and quick messages use a single preset")
    void testLimits() {
        String text = "é".repeat(64);
        byte[] longest = createLine(0, text.getBytes(StandardCharsets.UTF_8));
        Assertions.assertEquals(new ChatText(7, 2, text), ChatText.read(new InputBuffer(longest), LIMIT));
        byte[] tooLong = createLine(0, (text + "A").getBytes(StandardCharsets.UTF_8));
        Assertions.assertNull(ChatText.read(new InputBuffer(tooLong), LIMIT));

        Assertions.assertEquals("On my way", ChatText.read(new InputBuffer(createLine(1, new byte[]{7})), LIMIT).text());
        Assertions.assertNull(ChatText.read(new InputBuffer(createLine(1, new byte[]{8})), LIMIT));
    }

    /**
     * @param kind Zero for text, one for a quick message.
     * @param content The text, or the quick message's number.
     * @return A line from session seven to a team, as the server relays it.
     */

    private static byte[] createLine(int kind, byte[] content) {
        OutputBuffer line = new OutputBuffer();
        line.writeUnsignedByte(Packets.CHAT2.ordinal());
        line.writeInt(7);
        line.writeUnsignedByte(2);
        line.writeUnsignedByte(kind);
        line.writeInt(1);
        line.writeBytes(content);
        return line.toByteArray();
    }
}
