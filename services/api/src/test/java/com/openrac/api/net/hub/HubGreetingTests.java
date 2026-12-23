package com.openrac.api.net.hub;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.model.InputBuffer;
import com.openrac.common.net.packets.model.OutputBuffer;

import java.nio.BufferUnderflowException;
import java.util.List;

/**
 * What hubs of every age say when they accept the API.
 */

@DisplayName("Hub greeting")
class HubGreetingTests {
    @Test
    @DisplayName("READY accepts both historic fields independently and rejects invalid keys or trailers")
    void testFields() {
        String key = "ab".repeat(32);
        for (String network : List.of("", key)) {
            for (int flags : List.of(0, 3)) {
                OutputBuffer packet = new OutputBuffer();
                if (!network.isEmpty()) packet.writeString(network);
                if (flags != 0) packet.writeUnsignedByte(flags);
                HubGreeting greeting = HubGreeting.read(new InputBuffer(packet.toByteArray()));
                Assertions.assertEquals(network, greeting.networkKey());
                Assertions.assertEquals(flags, greeting.features());
            }
        }

        OutputBuffer invalid = new OutputBuffer();
        invalid.writeString("z".repeat(64));
        Assertions.assertThrows(BufferUnderflowException.class, () -> HubGreeting.read(new InputBuffer(invalid.toByteArray())));

        OutputBuffer extra = new OutputBuffer();
        extra.writeString(key);
        extra.writeShort((short) 3);
        Assertions.assertThrows(BufferUnderflowException.class, () -> HubGreeting.read(new InputBuffer(extra.toByteArray())));
    }
}
