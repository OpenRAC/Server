package com.openrac.server.game.party;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.openrac.server.game.relay.StateBundle;

/**
 * Checks which movement still counts as newer when it arrives late or out of order.
 */

@DisplayName("State Window Tests")
class StateWindowTests {
    @Test
    @DisplayName("The serial window handles wrap, reordering and half range")
    void testWindow() {
        StateWindow window = new StateWindow();
        Assertions.assertTrue(window.accept(1, -2, 0));
        Assertions.assertTrue(window.accept(1, 0, 0));
        Assertions.assertFalse(window.accept(1, -1, 0));
        Assertions.assertTrue(window.accept(1, -1, 1));
        Assertions.assertFalse(window.accept(1, 0, 1));
        Assertions.assertFalse(window.accept(1, Integer.MIN_VALUE, 0));
        Assertions.assertTrue(window.accept(1, 64, 0));
        Assertions.assertFalse(window.accept(1, 0, 1));
        Assertions.assertTrue(window.accept(1, 1, 1));
    }

    @Test
    @DisplayName("A claimed sample is handled for good, and a newer generation starts over")
    void testClaim() {
        StateWindow window = new StateWindow();

        Assertions.assertNull(window.getReceipt());
        Assertions.assertTrue(window.claim(-1, 7));
        Assertions.assertFalse(window.claim(-1, 7));
        Assertions.assertFalse(window.claim(-1, 6));
        Assertions.assertEquals(new StateBundle.Ack(0, -1, 7), window.getReceipt());

        // The counter skips zero when it wraps.
        Assertions.assertTrue(window.claim(1, 1));
        Assertions.assertFalse(window.claim(-1, 8));
        Assertions.assertEquals(new StateBundle.Ack(0, 1, 1), window.getReceipt());
    }
}
