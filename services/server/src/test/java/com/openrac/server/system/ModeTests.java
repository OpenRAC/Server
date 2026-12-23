package com.openrac.server.system;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What each mode a process runs in means.
 */

@DisplayName("Mode")
class ModeTests {
    @Test
    @DisplayName("A mode reads in any case and an unknown one means region")
    void testModes() {
        Assertions.assertEquals(Mode.REGION, Mode.get(" Region "));
        Assertions.assertEquals(Mode.ALL, Mode.get("ALL"));
        Assertions.assertEquals(Mode.REGION, Mode.get("nonsense"));
    }

    @Test
    @DisplayName("Independent modes skip hub registration")
    void testRegistration() {
        Assertions.assertFalse(Mode.get("Standalone").registers());
        Assertions.assertFalse(Mode.get(" private ").registers());
        Assertions.assertTrue(Mode.ALL.registers());
        Assertions.assertTrue(Mode.REGION.registers());
    }
}
