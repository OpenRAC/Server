package com.openrac.server.net.packets.game.out;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Packets;
import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.moderation.GameModeration.Action;

/**
 * The sanction frame byte by byte.
 */

@DisplayName("Sanction packet")
class SanctionPacketTests {
    @Test
    @DisplayName("Sanction frame and numbers")
    void testSanctionFrameAndNumbers() {
        Assertions.assertEquals(28, Packets.GAME_ADMIN.ordinal());
        Assertions.assertEquals(31, Packets.REPORT.ordinal());
        OutgoingPacket packet = new SanctionPacket(Action.VOICE, "Host", "Spam", Long.MAX_VALUE, "https://example.org/help", true, false);
        InputBuffer reader = new InputBuffer(packet.toByteArray());
        Assertions.assertEquals(29, reader.readUnsignedByte());
        Assertions.assertEquals(2, reader.readUnsignedByte());
        Assertions.assertEquals(1, reader.readUnsignedByte());
        Assertions.assertEquals(-1, reader.readInt());
        Assertions.assertEquals("Host", reader.readString());
        Assertions.assertEquals("Spam", reader.readString());
        Assertions.assertEquals("https://example.org/help", reader.readString());
        Assertions.assertEquals(0, reader.size());
    }
}
