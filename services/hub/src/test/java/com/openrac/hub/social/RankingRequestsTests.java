package com.openrac.hub.social;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Checks what a launcher may ask of the verified ladder.
 */

public class RankingRequestsTests extends HomeFixture {

    @Nested
    @DisplayName("Query Tests")
    class QueryTests {

        @Test
        @DisplayName("Index requests bound page and column numbers before lookup")
        public void testBounds() {
            for (String bad : List.of("3 0 3 1 1 33", "3 0 3 1 0 32", "4 0 100 1 1 1", "1 3 0 0 1 1"))
                Assertions.assertThrows(IllegalArgumentException.class, () -> RankingRequests.query(bad, null));

            refuse(signed(device, "receipt", now, "00"));
        }
    }
}
