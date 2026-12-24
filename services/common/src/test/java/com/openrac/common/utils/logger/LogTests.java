package com.openrac.common.utils.logger;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Checks which kinds of line each log level shows.
 */

@DisplayName("Log")
class LogTests {
    /**
     * @param level A level.
     * @return The kinds of line it shows, without the raw buffers every level shows.
     */

    private static List<LogType> getShown(DebugLevel level) {
        return Arrays.stream(LogType.values()).filter(type -> type != LogType.BUFFER && type.isShown(level)).toList();
    }

    @Test
    @DisplayName("Each level shows what the quieter ones do, and more")
    void testLevels() {
        List<LogType> errors = List.of(LogType.ERROR, LogType.CRITICAL);
        List<LogType> info = List.of(LogType.INFO, LogType.DEBUG, LogType.DEBUG_ERROR, LogType.NOTICE, LogType.WARNING, LogType.ERROR, LogType.CRITICAL);

        Assertions.assertEquals(List.of(), getShown(DebugLevel.NONE));
        Assertions.assertEquals(errors, getShown(DebugLevel.ERROR));
        Assertions.assertEquals(List.of(LogType.WARNING, LogType.ERROR, LogType.CRITICAL), getShown(DebugLevel.WARNING));
        Assertions.assertEquals(info, getShown(DebugLevel.INFO));
        Assertions.assertEquals(8, getShown(DebugLevel.VERBOSE).size());
        Assertions.assertEquals(8, getShown(DebugLevel.ALL).size());
    }

    @Test
    @DisplayName("A level's name means the same in every language")
    void testNames() {
        Locale previous = Locale.getDefault();

        try {
            // Turkish lower-cases I to a letter without a dot.
            Locale.setDefault(Locale.forLanguageTag("tr"));

            Assertions.assertEquals(DebugLevel.WARNING, Log.toLevel("WARNING"));
            Assertions.assertEquals(DebugLevel.INFO, Log.toLevel("INFO"));
        } finally {
            Locale.setDefault(previous);
        }
    }
}
