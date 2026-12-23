package com.openrac.hub.directory;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Checks the wait before a recovery without the paper key takes effect.
 */

public class RecoveryWaitTests {

    @Nested
    @DisplayName("Wait Tests")
    class WaitTests {

        @Test
        @DisplayName("Only one weak recovery runs, waiting 72 hours with a seven day veto")
        public void testWaitAndCancel() {
            RecoveryWait request = RecoveryWait.empty.begin("next", 0);

            Assertions.assertThrows(IllegalArgumentException.class, () -> request.begin("another", 1));
            Assertions.assertThrows(IllegalArgumentException.class, () -> request.finish(259199));
            Assertions.assertEquals("next", request.finish(259200));

            RecoveryWait veto = request.cancel(1);

            Assertions.assertThrows(IllegalArgumentException.class, () -> veto.finish(259200));
            Assertions.assertThrows(IllegalArgumentException.class, () -> veto.begin("later", 604800));
            Assertions.assertEquals("later", veto.begin("later", 604801).candidate());
        }
    }
}
