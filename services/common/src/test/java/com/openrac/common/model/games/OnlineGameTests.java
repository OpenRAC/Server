package com.openrac.common.model.games;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tells the online games apart by their families, versions, result layouts and programs.
 */

@DisplayName("Online Game")
class OnlineGameTests {
    @Test
    @DisplayName("Families and versions name their game and nothing else does")
    void testNames() {
        Assertions.assertEquals(OnlineGame.DEADLOCKED, OnlineGame.get("rac4-60-1"));
        Assertions.assertEquals(OnlineGame.UP_YOUR_ARSENAL, OnlineGame.get("rac3-pal-1"));
        Assertions.assertNull(OnlineGame.get("rac1-60-1"));
        Assertions.assertNull(OnlineGame.get("rac4-60-2"));

        Assertions.assertEquals(OnlineGame.DEADLOCKED, OnlineGame.find("rac4-online-1"));
        Assertions.assertNull(OnlineGame.find("rac41-online-1"));

        Assertions.assertTrue(OnlineGame.isShared("rac4-60-1"));
        Assertions.assertFalse(OnlineGame.isShared("rac3-pal-1"));
        Assertions.assertFalse(OnlineGame.isShared("rac2-60-1"));

        for (OnlineGame game : OnlineGame.values()) Assertions.assertEquals(game, OnlineGame.getBySchema(game.getSchema()));
    }

    @Test
    @DisplayName("A split screen program belongs to its own map")
    void testPrograms() {
        Assertions.assertTrue(OnlineGame.DEADLOCKED.isProgramOf(41, 41));
        Assertions.assertTrue(OnlineGame.DEADLOCKED.isProgramOf(61, 41));
        Assertions.assertFalse(OnlineGame.DEADLOCKED.isProgramOf(51, 41));
        Assertions.assertFalse(OnlineGame.DEADLOCKED.isProgramOf(43, 43));
        Assertions.assertTrue(OnlineGame.DEADLOCKED.isProgram(74));
        Assertions.assertFalse(OnlineGame.DEADLOCKED.isProgram(63));

        Assertions.assertTrue(OnlineGame.UP_YOUR_ARSENAL.isProgramOf(51, 41));
        Assertions.assertFalse(OnlineGame.UP_YOUR_ARSENAL.isProgramOf(52, 41));
    }
}
