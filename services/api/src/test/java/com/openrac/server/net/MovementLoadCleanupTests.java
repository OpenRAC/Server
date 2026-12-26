package com.openrac.server.net;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Checks shutdown without launching a load run.
 */

@DisplayName("Movement load cleanup")
class MovementLoadCleanupTests {
    /**
     * A failed lane still leaves other lanes and players to close.
     */

    @Nested
    @DisplayName("Shutdown order")
    class ShutdownTests {
        @Test
        @DisplayName("A failed lane leaves no resource behind and reports each failure")
        void testFailure() {
            List<String> closed = new ArrayList<>();
            IOException lane = new IOException("Lane failed");
            IOException player = new IOException("Player failed");
            List<AutoCloseable> resources = List.of(() -> {
                throw lane;
            }, () -> closed.add("other lane"), () -> {
                throw player;
            }, () -> closed.add("other player"));

            Exception failure = Assertions.assertThrows(IOException.class, () -> MovementLoad.closeAll(resources));

            Assertions.assertSame(lane, failure);
            Assertions.assertArrayEquals(new Throwable[] {player}, failure.getSuppressed());
            Assertions.assertEquals(List.of("other lane", "other player"), closed);
        }
    }
}
