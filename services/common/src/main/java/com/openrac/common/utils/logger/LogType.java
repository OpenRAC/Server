package com.openrac.common.utils.logger;

import java.util.Set;

/**
 * The kinds of line the logger prints, each with its colour and the levels that show it.
 */

enum LogType {
    INFO("INFO", 28, DebugLevel.INFO, DebugLevel.VERBOSE, DebugLevel.ALL),
    DEBUG("DEBUG", 36, DebugLevel.INFO, DebugLevel.ALL),
    DEBUG_ERROR("DEBUG ERROR", 35, DebugLevel.INFO, DebugLevel.ALL),
    VERBOSE("VERBOSE", 90, DebugLevel.VERBOSE, DebugLevel.ALL),
    NOTICE("NOTICE", 32, DebugLevel.INFO, DebugLevel.ALL),
    WARNING("WARNING", 33, DebugLevel.WARNING, DebugLevel.ALL),
    ERROR("ERROR", 31, DebugLevel.ERROR, DebugLevel.ALL),
    CRITICAL("CRITICAL", 41, DebugLevel.ERROR, DebugLevel.ALL),
    BUFFER("BUFFER", 36, DebugLevel.values());

    private final String label;
    private final int colour; // An ANSI colour code.
    private final Set<DebugLevel> levels;

    /**
     * @param label The word between the brackets.
     * @param colour Its ANSI colour code.
     * @param levels The levels that show it.
     */

    LogType(String label, int colour, DebugLevel... levels) {
        this.label = label;
        this.colour = colour;
        this.levels = Set.of(levels);
    }

    /**
     * @param level The active level.
     * @return Whether that level shows this line.
     */

    boolean isShown(DebugLevel level) {
        return levels.contains(level);
    }

    /**
     * @return The word between the brackets.
     */

    String getLabel() {
        return label;
    }

    /**
     * @return Its ANSI colour code.
     */

    int getColour() {
        return colour;
    }
}
