package com.openrac.server.game.relay;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;

/**
 * Checks the short form of a bundle byte by byte, and what is no bundle at all.
 */

@DisplayName("Compact Bundle Tests")
class CompactBundleTests {
    /* The zero, the form, generation 7, seats 0 to 3 and 23 wanted, seats 1 and 23 acked with 0x0102
       and 0xFFFE, then two samples: one for everybody and one for seat 5. */
    private static final byte[] BODY = HexFormat.of().parseHex("00000000" + "81" + "07" + "0080000f" + "00800002" + "0102" + "fffe"
            + "0008" + "ff" + "07" + "0009" + "80" + "09" + "aabb" + "0006" + "05" + "08" + "0001" + "50" + "0e");

    @Test
    @DisplayName("Every field of a client's bundle is where the protocol says")
    void testRead() {
        CompactBundle bundle = CompactBundle.read(BODY);

        Assertions.assertEquals(7, bundle.generation());
        Assertions.assertEquals(0x0080000F, bundle.wanted());
        Assertions.assertEquals(List.of(new CompactBundle.Ack(1, 0x0102), new CompactBundle.Ack(23, 0xFFFE)), bundle.acks());
        Assertions.assertEquals(2, bundle.samples().size());

        CompactBundle.Sample first = bundle.samples().getFirst();
        CompactBundle.Sample second = bundle.samples().getLast();

        Assertions.assertEquals(List.of(0xFF, 7, 9), List.of(first.seat(), first.generation(), first.sequence()));
        Assertions.assertArrayEquals(HexFormat.of().parseHex("0a800209aabb"), first.data());
        Assertions.assertEquals(List.of(5, 8, 1), List.of(second.seat(), second.generation(), second.sequence()));
        Assertions.assertArrayEquals(HexFormat.of().parseHex("0a50020e"), second.data());
    }

    @Test
    @DisplayName("The server's bundle names its ack and leaves the place empty without one")
    void testWrite() {
        byte[] sample = HexFormat.of().parseHex("0207000980 09aa".replace(" ", ""));

        Assertions.assertEquals("00000000" + "82" + "04" + "01" + "fffe" + "0007" + "0207000980" + "09aa",
                HexFormat.of().formatHex(CompactBundle.serialize(new StateBundle.Ack(0, 0x1204, 0x5FFFE), List.of(sample))));
        Assertions.assertEquals("00000000" + "82" + "00" + "00" + "0000" + "0007" + "0207000980" + "09aa",
                HexFormat.of().formatHex(CompactBundle.serialize(null, List.of(sample))));
    }

    /**
     * Checks truncated samples, the repeat window and arbitrary input.
     */

    @Nested
    @DisplayName("Input bounds")
    class InputTests {
        @Test
        @DisplayName("A bundle that is cut, too long or from a seat no room has is refused whole")
        void testMalformed() {
            for (int length = 0; length < BODY.length; length++) {
                // The first sample ends there, which is a shorter bundle.
                if (length == BODY.length - 8) continue;

                Assertions.assertNull(CompactBundle.read(Arrays.copyOf(BODY, length)), "Cut to " + length);
            }

            Assertions.assertNull(CompactBundle.read(Arrays.copyOf(BODY, BODY.length + 1)));
            Assertions.assertNull(CompactBundle.read(new byte[1163]));

            byte[] generation = BODY.clone();
            generation[3] = 1;
            Assertions.assertNull(CompactBundle.read(generation));

            byte[] seat = BODY.clone();
            seat[10] = 1;
            Assertions.assertNull(CompactBundle.read(seat));

            byte[] length = BODY.clone();
            length[19] = 5;
            Assertions.assertNull(CompactBundle.read(length));
        }

        @Test
        @DisplayName("A short bundle holds one window even with tiny samples")
        void testWindow() {
            ByteBuffer body = ByteBuffer.allocate(14 + 33 * 8).putInt(0).put((byte) 0x81).put((byte) 1).putLong(0);

            for (int i = 1; i <= 33; i++) body.putShort((short) 6).putShort((short) 1).putShort((short) i).putShort((short) 9);

            Assertions.assertEquals(32, CompactBundle.read(Arrays.copyOf(body.array(), 14 + 32 * 8)).samples().size());
            Assertions.assertNull(CompactBundle.read(body.array()));
        }

        @Test
        @DisplayName("Random bytes never break the reader")
        void testRandom() {
            Random random = new Random(5);

            for (int round = 0; round < 20_000; round++) {
                byte[] body = Arrays.copyOf(BODY, random.nextInt(60));

                for (int i = random.nextInt(4); i >= 0 && body.length > 5; i--) body[5 + random.nextInt(body.length - 5)] = (byte) random.nextInt();

                CompactBundle bundle = CompactBundle.read(body);

                // What it takes has at least one sample with a channel.
                if (bundle != null) for (CompactBundle.Sample sample : bundle.samples()) Assertions.assertTrue(sample.data().length >= 4);
            }
        }
    }

    @Test
    @DisplayName("Low bits mean the nearest number, also where the counter wraps")
    void testResolve() {
        Assertions.assertEquals(0x1_0002, CompactBundle.resolve(0xFFFE, 2, 16));
        Assertions.assertEquals(0xFFFE, CompactBundle.resolve(0x1_0002, 0xFFFE, 16));
        Assertions.assertEquals(-1, CompactBundle.resolve(3, 0xFF, 8));
        Assertions.assertEquals(256, CompactBundle.resolve(255, 0, 8));
        Assertions.assertEquals(Integer.MIN_VALUE, CompactBundle.resolve(Integer.MAX_VALUE, 0, 16));
        Assertions.assertEquals(7, CompactBundle.resolve(7, 7, 8));
    }
}
