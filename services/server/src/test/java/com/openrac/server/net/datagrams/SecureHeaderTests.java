package com.openrac.server.net.datagrams;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.common.net.packets.Opcodes;

import java.util.Arrays;
import java.util.HexFormat;

/**
 * Checks which datagrams are taken for ours before anything is decrypted.
 */

@DisplayName("Secure Header Tests")
class SecureHeaderTests {
    private static final String PEER = "0000000100000002"; // The session, then its generation.
    private static final String TAG = "00".repeat(16);
    private static final byte[] BIND = HexFormat.of().parseHex("d55241430100" + PEER + "0000000000000001" + "01" + TAG);
    private static final byte[] FRAME = HexFormat.of().parseHex("d55241430101" + PEER + "0000000000000001" + "000000010000000107" + TAG);

    /**
     * Reads a header, which must not move the buffer.
     * @param bytes The whole datagram.
     * @return The header, or null when it is refused.
     */

    private static SecureHeader read(byte[] bytes) {
        ByteBuf wire = Unpooled.wrappedBuffer(bytes);
        SecureHeader header = SecureHeader.read(wire);

        Assertions.assertEquals(0, wire.readerIndex());

        return header;
    }

    /**
     * @param datagram A valid datagram.
     * @param offset The byte to change.
     * @param value Its new value.
     * @return The changed copy.
     */

    private static byte[] change(byte[] datagram, int offset, int value) {
        byte[] bytes = datagram.clone();

        bytes[offset] = (byte) value;

        return bytes;
    }

    @Test
    @DisplayName("A bind and a voice frame are read with their peer and number")
    void testSamples() {
        Assertions.assertEquals(new SecureHeader(Opcodes.Datagram.BIND, 1, 2, 1), read(BIND));
        Assertions.assertEquals(new SecureHeader(Opcodes.Datagram.VOICE, 1, 2, 1), read(FRAME));
    }

    @Test
    @DisplayName("Another magic, version, kind or number is refused")
    void testForeign() {
        Assertions.assertNull(read(change(BIND, 0, 0)));
        Assertions.assertNull(read(change(BIND, 4, 2)));
        Assertions.assertNull(read(change(BIND, 5, 9)));
        Assertions.assertNull(read(change(BIND, 21, 0)));
        Assertions.assertNull(read(change(BIND, 14, 0x80)));
    }

    @Test
    @DisplayName("Each kind is only taken in the sizes a client sends")
    void testSizes() {
        for (int length = 0; length < 512; length++) {
            Assertions.assertEquals(length == 39, read(Arrays.copyOf(BIND, length)) != null, "bind of " + length);
            Assertions.assertEquals(length > 46 && length <= 396, read(Arrays.copyOf(FRAME, length)) != null, "voice of " + length);
        }
    }
}
