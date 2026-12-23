package com.openrac.server.game.voice;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Checks who may speak when more players talk than one audience carries.
 */

@DisplayName("Speaker Slots Tests")
class SpeakerSlotsTests {
    @Test
    @DisplayName("Each new speaker displaces the longest talker without open mic churn")
    void testSlots() {
        SpeakerSlots slots = new SpeakerSlots();
        for (int id = 4; id >= 1; id--) Assertions.assertTrue(slots.take(id, (5 - id) * 1000L));
        Assertions.assertTrue(slots.take(4, 5000));
        Assertions.assertTrue(slots.take(5, 6000));
        Assertions.assertFalse(slots.take(4, 7000));
        Assertions.assertTrue(slots.take(6, 8000));
        Assertions.assertFalse(slots.take(3, 9000));
        Assertions.assertTrue(slots.take(4, 410_000_000L));
    }
}
