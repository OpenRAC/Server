package com.openrac.server.game.rac4;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Random;

/**
 * Decodes Deadlocked's sends cut short, with bits flipped and made of nothing but chance.
 */

@DisplayName("Rac4 Message")
class Rac4MessageTests {
    private static final int[] WIDTHS = {2, 8, 10, 16, 17, 24};
    private static final int RANDOM_SENDS = 200_000;
    private static final int MAX_BYTES = 0x700;

    /**
     * @return One valid send of each layout.
     */

    private static byte[][] createSends() {
        return new byte[][]{
                ArenaRoom.createSettings(41, 0, 0, 1),
                ArenaRoom.createPacket(1, 0x1C).put(4 + 0x18, (byte) 14).array(),
                ArenaRoom.createPacket(3, 0x12).put(4, (byte) 4).put(4 + 7, (byte) 2).array(),
                ArenaRoom.createPacket(4, 0x18).putShort(4 + 0x10, (short) -1).putShort(4 + 0x12, (short) -1).array(),
                ArenaRoom.createPacket(5, 0x4E8).array(),
                ArenaRoom.createPacket(9, 0x31).put(4 + 0x17, (byte) 1).array(),
                ArenaRoom.createPacket(12, 14).putInt(4, 2 << 4).array(),
                ArenaRoom.createPacket(13, 52).array(),
                ArenaRoom.createPacket(19, 0x58).put(4, (byte) 1).array(),
                ArenaRoom.createPacket(21, 0xF8).put(4, (byte) 1).array()
        };
    }

    @Test
    @DisplayName("No send decodes with a byte missing")
    void testTruncation() {
        for (byte[] send : createSends()) {
            Assertions.assertNotNull(Rac4Message.decode(send, 10), "channel " + send[3]);

            for (int length = 0; length < send.length; length++) Assertions.assertNull(Rac4Message.decode(Arrays.copyOf(send, length), 10), "channel " + send[3]);
        }
    }

    @Test
    @DisplayName("A flipped bit never breaks the decoder or names a player outside the room")
    void testFlippedBits() {
        for (byte[] send : createSends())
            for (int bit = 0; bit < send.length * 8; bit++) {
                send[bit / 8] ^= (byte) (1 << bit % 8);

                for (int width : WIDTHS) Rac4Message.decode(send, width);

                send[bit / 8] ^= (byte) (1 << bit % 8);
            }

        byte[] shot = ArenaRoom.createPacket(14, 0x28).put(6, (byte) 9).array();

        Assertions.assertNotNull(Rac4Message.decode(shot, 10));
        Assertions.assertNull(Rac4Message.decode(shot, 9));
    }

    @Test
    @DisplayName("Random bytes behind a real head are judged without an error")
    void testRandomSends() {
        Random random = new Random(4);

        for (int i = 0; i < RANDOM_SENDS; i++) {
            byte[] send = new byte[random.nextInt(MAX_BYTES)];

            random.nextBytes(send);

            // Most of them get past the kind, the class and the channel.
            if (send.length > 4 && i % 4 != 0) {
                send[0] = (byte) random.nextInt(11);
                send[1] = send[0] == 1 ? 2 : (byte) 0x40;
                send[2] = send[0] == 1 ? (byte) random.nextInt(24) : 2;
                send[3] = send[0] == 1 ? send[3] : (byte) random.nextInt(24);
            }

            Rac4Message.decode(send, WIDTHS[i % WIDTHS.length]);
        }
    }
}
