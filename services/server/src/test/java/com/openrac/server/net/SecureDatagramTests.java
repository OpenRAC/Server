package com.openrac.server.net;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Deterministic tests of the replay window and speaker leases.
 */

@DisplayName("Secure Datagram Tests")
class SecureDatagramTests {

    @Nested
    @DisplayName("Window Tests")
    class WindowTests {
        @Test
        @DisplayName("A reordered sequence is accepted once")
        void testWindow() {
            SecureDatagram.Window window = new SecureDatagram.Window();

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

    @Nested
    @DisplayName("Speaker Slot Tests")
    class SpeakerSlotTests {
        @Test
        @DisplayName("A fifth speaker waits, then replaces the oldest")
        void testSlots() {
            SpeakerSlots slots = new SpeakerSlots();

            for (long tick = 0; tick < 10_000_000_000L; tick += 100_000_000L) {
                for (int id = 1; id <= 4; id++) Assertions.assertTrue(slots.take(id, tick));

                Assertions.assertFalse(slots.take(5, tick));
            }
            Assertions.assertTrue(slots.take(5, 10_000_000_000L));
            Assertions.assertFalse(slots.take(1, 10_000_001_000L));
            Assertions.assertTrue(slots.take(1, 10_400_000_000L));
        }
    }
}
