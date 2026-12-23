package com.openrac.server.game.party;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Checks which movement still counts as newer when it arrives late or out of order.
 */

@DisplayName("State Window Tests")
class StateWindowTests {
    @Test
    @DisplayName("The serial window handles wrap, reordering and half range")
    void testWindow() {
        StateWindow window = new StateWindow();
        Assertions.assertTrue(window.accept(-2, 0));
        Assertions.assertTrue(window.accept(0, 0));
        Assertions.assertFalse(window.accept(-1, 0));
        Assertions.assertTrue(window.accept(-1, 1));
        Assertions.assertFalse(window.accept(0, 1));
        Assertions.assertFalse(window.accept(Integer.MIN_VALUE, 0));
        Assertions.assertTrue(window.accept(64, 0));
        Assertions.assertFalse(window.accept(0, 1));
        Assertions.assertTrue(window.accept(1, 1));
    }
}
