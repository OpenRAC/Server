package com.openrac.server.net;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.Random;

/**
 * Checks the clocks used by load clients without opening a connection.
 */

@DisplayName("Load wire tests")
class LoadWireTests {
    /**
     * Both directions have their own queue of TCP frames.
     */

    @Nested
    @DisplayName("Scheduled frames")
    class FrameTests {
        @Test
        @DisplayName("Jitter cannot reverse scheduled TCP arrivals")
        void testOrder() throws Exception {
            LoadPlan plan = LoadPlan.parse(new String[] {"line=5,80,100"});
            LoadWire wire = new LoadWire(plan, 0, new Random(5));
            long previous = System.nanoTime() + 80_000_000L;

            for (int i = 0; i < 100; i++) {
                long arrival = wire.passFrame(false, 32);

                Assertions.assertTrue(arrival >= previous);
                previous = arrival;
            }
        }
    }
}
