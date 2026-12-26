package com.openrac.server.net;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Checks how timing buckets are reported.
 */

@DisplayName("Load tally tests")
class LoadTallyTests {
    /**
     * A run may hear no events at all.
     */

    @Nested
    @DisplayName("Arrival ages")
    class AgeTests {
        @Test
        @DisplayName("An empty histogram differs from a single fast arrival")
        void testEmpty() {
            LoadTally tally = new LoadTally();

            tally.expect(1);
            Assertions.assertEquals(0, tally.getResult().p99());
            tally.arrive(1);
            Assertions.assertEquals(0.1, tally.getResult().p99());
        }
    }
}
