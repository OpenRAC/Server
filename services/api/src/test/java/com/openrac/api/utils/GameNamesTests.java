package com.openrac.api.utils;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Readable names for the numbers games use.
 */

@DisplayName("Game names")
class GameNamesTests {
    @Test
    @DisplayName("Unknown codes say so")
    void testUnknownCodes() {
        Assertions.assertEquals("Unknown (99)", GameNames.getMapName("rac3-60-1", 99));
        Assertions.assertEquals("Unknown (rac9-1-1)", GameNames.getGameName("rac9-1-1"));
        Assertions.assertEquals("Unknown (4)", GameNames.getDiscName("4"));
    }

    @Test
    @DisplayName("A room without a choice yet says so, and a game without modes has none")
    void testMapsAndModes() {
        Assertions.assertEquals("Not chosen yet", GameNames.getMapName("rac3-pal-1", 0));
        Assertions.assertEquals("Not chosen yet", GameNames.getModeName("rac3-pal-1", 0, 0));
        Assertions.assertEquals("Siege", GameNames.getModeName("rac3-pal-1", 40, 0));
        Assertions.assertNull(GameNames.getMapName("rac1-60-1", 0));
        Assertions.assertNull(GameNames.getModeName("rac1-60-1", 0, 0));
        Assertions.assertEquals("Up Your Arsenal (PAL)", GameNames.getGameName("rac3-pal-1"));
    }
}
