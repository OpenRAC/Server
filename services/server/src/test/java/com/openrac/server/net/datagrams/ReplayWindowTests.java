package com.openrac.server.net.datagrams;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Checks which datagram numbers are taken, once each and not too late.
 */

@DisplayName("Replay Window Tests")
class ReplayWindowTests {
    @Test
    @DisplayName("A reordered sequence is accepted once")
    void testWindow() {
        ReplayWindow window = new ReplayWindow();

        Assertions.assertFalse(window.accept(0));
        Assertions.assertTrue(window.accept(65));
        Assertions.assertFalse(window.accept(1));
        Assertions.assertTrue(window.accept(2));
        Assertions.assertFalse(window.accept(2));
        Assertions.assertTrue(window.accept(64));
        Assertions.assertFalse(window.accept(65));
        Assertions.assertTrue(window.accept(Long.MAX_VALUE));
        Assertions.assertFalse(window.accept(65));
    }
}
