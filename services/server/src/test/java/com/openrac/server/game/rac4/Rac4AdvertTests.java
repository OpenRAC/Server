package com.openrac.server.game.rac4;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

/**
 * Reads what a host of Deadlocked lists its room with.
 */

@DisplayName("Rac4 Advert")
class Rac4AdvertTests {
    private static final int BYTES = 126;

    /**
     * @return A room for 24 on map 41, called Arena.
     */

    private static byte[] create() {
        byte[] advert = Arrays.copyOf(new byte[]{1, 2, 41, 3, 24, 0, 'A', 'r', 'e', 'n', 'a'}, BYTES);

        advert[38 + 0x19] = 20;
        advert[38 + 0x22] = 1;

        return advert;
    }

    @Test
    @DisplayName("The advert names the size within the party's own")
    void testLimit() {
        Assertions.assertEquals(24, Rac4Advert.limit(create(), 24));
        Assertions.assertEquals(10, Rac4Advert.limit(create(), 10));
    }

    @Test
    @DisplayName("A damaged advert admits nobody")
    void testDamage() {
        // Each pair is a byte and a value it cannot have.
        int[][] damages = {{0, 2}, {1, 5}, {2, 43}, {3, 25}, {4, 1}, {4, 25}, {5, 2}, {6, 0}, {7, 200}};

        for (int[] damage : damages) {
            byte[] advert = create();

            advert[damage[0]] = (byte) damage[1];
            Assertions.assertEquals(0, Rac4Advert.limit(advert, 24), "byte " + damage[0]);
        }

        Assertions.assertEquals(0, Rac4Advert.limit(new byte[0], 24));
        Assertions.assertEquals(0, Rac4Advert.limit(Arrays.copyOf(create(), BYTES - 1), 24));
        Assertions.assertEquals(0, Rac4Advert.limit(Arrays.copyOf(create(), BYTES + 1), 24));
    }

    @Test
    @DisplayName("Its rules count until the host sends them to the players")
    void testRules() {
        try (ArenaRoom room = new ArenaRoom(10, 2)) {
            room.getParty().getSettings().setAdvert(create());
            room.seat(41, 2);
            Assertions.assertFalse(room.getRelay().isIndividual());
            Assertions.assertEquals(20, room.getRelay().getLimit());

            Assertions.assertTrue(room.send(0, -1, ArenaRoom.createRules(false, 5)));
            Assertions.assertEquals(5, room.getRelay().getLimit());
        }
    }
}
