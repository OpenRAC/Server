package com.openrac.api;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.net.packets.model.Admin;
import com.openrac.net.packets.model.InputBuffer;
import com.openrac.net.packets.model.OutputBuffer;

import java.nio.BufferUnderflowException;
import java.util.List;

/** Only a trusted API request scope can supply the forwarding address. */
@DisplayName("Social transport address")
class SocialAddressTests {
    @Test
    @DisplayName("READY accepts both historic fields independently and rejects invalid keys or trailers")
    void ready() {
        String key = "ab".repeat(32);
        for (String network : List.of("", key)) {
            for (int flags : List.of(0, 3)) {
                OutputBuffer packet = new OutputBuffer();
                if (!network.isEmpty()) packet.writeString(network);
                if (flags != 0) packet.writeUnsignedByte(flags);
                AdminClient.Ready parsed = new AdminClient.Ready(new InputBuffer(packet.toByteArray()));
                Assertions.assertEquals(network, parsed.networkKey);
                Assertions.assertEquals(flags, parsed.features);
            }
        }
        OutputBuffer invalid = new OutputBuffer();
        invalid.writeString("z".repeat(64));
        Assertions.assertThrows(BufferUnderflowException.class, () -> new AdminClient.Ready(new InputBuffer(invalid.toByteArray())));
        OutputBuffer extra = new OutputBuffer();
        extra.writeString(key);
        extra.writeShort((short) 3);
        Assertions.assertThrows(BufferUnderflowException.class, () -> new AdminClient.Ready(new InputBuffer(extra.toByteArray())));
    }

    @Test
    @DisplayName("Only write operations negotiated with a new hub carry a network address")
    void address() {
        String network = "2001:db8::1";
        ScopedValue.where(AdminClient.source, network).run(() -> {
            for (Admin.WebOp operation : Admin.WebOp.values()) {
                Admin.WebRequest request = new Admin.WebRequest(operation, 1, 2, "value", "proof");
                Assertions.assertSame(request, AdminClient.withSource(request, Admin.READY_REMOVE_NAME));
                Admin.WebRequest forwarded = AdminClient.withSource(request, Admin.READY_SOCIAL_ADDRESS);
                switch (operation) {
                    case INVITE, ACCEPT, REMOVE, UNBLOCK, LEAVE ->
                            Assertions.assertEquals(new Admin.WebRequest(operation, 1, 2, network, "proof"), forwarded);
                    default -> Assertions.assertSame(request, forwarded);
                }
            }
        });
    }
}
