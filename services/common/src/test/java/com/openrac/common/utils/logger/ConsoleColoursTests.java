package com.openrac.common.utils.logger;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

/**
 * Checks where the logger colours its lines.
 */

@DisplayName("Console colours")
class ConsoleColoursTests {
    @Test
    @DisplayName("Linux and macOS keep their colours, with or without a terminal")
    void testOtherSystems() {
        Assertions.assertTrue(ConsoleColours.isSupported("Linux", "xterm"));
        Assertions.assertTrue(ConsoleColours.isSupported("Linux", null));
        Assertions.assertTrue(ConsoleColours.isSupported("Mac OS X", null));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    @DisplayName("A Windows that cannot be asked gets plain text")
    void testNoConsole() {
        Assertions.assertFalse(ConsoleColours.isSupported("Windows 11", "xterm"));
    }
}
