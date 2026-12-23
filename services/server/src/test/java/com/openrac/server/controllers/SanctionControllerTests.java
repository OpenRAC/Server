package com.openrac.server.controllers;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutgoingPacket;
import com.openrac.common.net.packets.model.moderation.GameModeration.Action;

/**
 * What a banned player is told before its connection closes.
 */

@DisplayName("Sanctions")
class SanctionControllerTests {
    @Test
    @DisplayName("Refusal before login")
    void testRefusalBeforeLogin() {
        EmbeddedChannel channel = new EmbeddedChannel();
        Assertions.assertTrue(SanctionController.refuseBanned(channel, true, 0, "", "", "", true));
        OutgoingPacket response = channel.readOutbound();
        InputBuffer frame = new InputBuffer(response.toByteArray());
        Assertions.assertEquals(29, frame.readUnsignedByte());
        Assertions.assertEquals(Action.KEY.ordinal(), frame.readUnsignedByte());
        Assertions.assertEquals(2, frame.readUnsignedByte());
        Assertions.assertEquals(-1, frame.readInt());
        Assertions.assertFalse(frame.readString().isBlank());
        Assertions.assertFalse(frame.readString().isBlank());
        Assertions.assertFalse(channel.isOpen());
    }
}
