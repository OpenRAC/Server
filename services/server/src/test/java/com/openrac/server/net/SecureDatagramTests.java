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
}
