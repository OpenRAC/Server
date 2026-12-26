package com.openrac.server.game.rac4;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.stream.IntStream;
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
                createClaim().array(),
                ArenaRoom.createPacket(19, 0x58).put(4, (byte) 1).array(),
                ArenaRoom.createPacket(21, 0xF8).put(4, (byte) 1).array()
        };
    }

    /**
     * @return A claim that the player in slot 1 hit the one in slot 0 with the wrench.
     */

    private static ByteBuffer createClaim() {
        return ArenaRoom.createPacket(13, 52).put(5, (byte) 1).put(6, (byte) 1).putFloat(4 + 16, 10);
    }

    /**
     * @param send A send.
     * @param width The room's slots.
     * @return Whether it decodes there.
     */

    private static boolean isTaken(ByteBuffer send, int width) {
        return Rac4Message.decode(send.array(), width) != null;
    }

    @Nested
    @DisplayName("Field Tests")
    class FieldTests {
        @Test
        @DisplayName("Who carries the title and who goes on alone are named as the games read them")
        void testNamedPlayers() {
            for (int channel : new int[] {16, 17}) {
                // Only large rooms read more than four bits.
                Assertions.assertTrue(isTaken(ArenaRoom.createPacket(channel, 1).put(4, (byte) 0x23), 10));
                Assertions.assertTrue(isTaken(ArenaRoom.createPacket(channel, 1).put(4, (byte) 23), 24));
                Assertions.assertTrue(isTaken(ArenaRoom.createPacket(channel, 1).put(4, (byte) 255), 24));

                for (int slot : new int[] {24, 32, 0x23}) Assertions.assertFalse(isTaken(ArenaRoom.createPacket(channel, 1).put(4, (byte) slot), 24), "slot " + slot);
            }
        }

        @Test
        @DisplayName("Damage of a kind the game does nothing with is refused")
        void testDamageKinds() {
            for (int kind : new int[] {0, 5, 0x80, 0x85}) Assertions.assertFalse(isTaken(ArenaRoom.createPacket(1, 28).put(4 + 24, (byte) kind), 10), "kind " + kind);
            for (int kind : new int[] {6, 13, 14, 0x86}) Assertions.assertTrue(isTaken(ArenaRoom.createPacket(1, 28).put(4 + 24, (byte) kind), 10), "kind " + kind);
        }

        @Test
        @DisplayName("A hit claim the target's game would drop is refused here")
        void testClaims() {
            Assertions.assertTrue(isTaken(createClaim(), 10));

            // The target, the weapon, the bits and the flags.
            Assertions.assertFalse(isTaken(createClaim().put(4, (byte) 1), 10));
            Assertions.assertFalse(isTaken(createClaim().put(4, (byte) 10), 10));
            Assertions.assertFalse(isTaken(createClaim().put(6, (byte) 0), 10));
            Assertions.assertFalse(isTaken(createClaim().put(6, (byte) 4), 10));
            Assertions.assertFalse(isTaken(createClaim().put(7, (byte) 4), 10));
            Assertions.assertFalse(isTaken(createClaim().putInt(4 + 12, 2), 10));

            // The damage, the push and the place.
            for (float damage : new float[] {0, -1, 10_000, Float.NaN}) Assertions.assertFalse(isTaken(createClaim().putFloat(4 + 16, damage), 10), "damage " + damage);

            Assertions.assertFalse(isTaken(createClaim().putFloat(4 + 24, -10_000), 10));
            Assertions.assertFalse(isTaken(createClaim().putFloat(4 + 40, -1), 10));
            Assertions.assertFalse(isTaken(createClaim().putFloat(4 + 48, 1_025), 10));
        }

        @Test
        @DisplayName("A team is below the room's width")
        void testTeams() {
            byte[] settings = ArenaRoom.createSettings(41, 2, 0, 1);

            Assertions.assertNotNull(Rac4Message.decode(settings, 8));
            settings[17 + 0xFA] = 8;
            Assertions.assertNull(Rac4Message.decode(settings, 8));
            Assertions.assertNotNull(Rac4Message.decode(settings, 10));

            // Alone everybody has a team of his own, in either half.
            settings[17 + 0xFA] = 23;
            Assertions.assertNull(Rac4Message.decode(settings, 10));
            Assertions.assertNotNull(Rac4Message.decode(settings, 24));

            byte[] wide = ArenaRoom.createWideSettings(IntStream.range(0, 24).toArray());

            wide[5 + 25 * 14] = 23;
            Assertions.assertNotNull(Rac4Message.decode(wide, 24));
            wide[5 + 25 * 14] = 24;
            Assertions.assertNull(Rac4Message.decode(wide, 24));
        }
    }

    @Nested
    @DisplayName("Damaged Send Tests")
    class DamagedTests {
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
}
