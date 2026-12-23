package com.openrac.common.utils.logger;

/**
 * The kinds of line the logger prints, each with its colour and the first level that shows it.
 */

enum LogType {
    INFO("INFO", 28, DebugLevel.INFO),
    DEBUG("DEBUG", 36, DebugLevel.INFO),
    DEBUG_ERROR("DEBUG ERROR", 35, DebugLevel.INFO),
    VERBOSE("VERBOSE", 90, DebugLevel.VERBOSE),
    NOTICE("NOTICE", 32, DebugLevel.INFO),
    WARNING("WARNING", 33, DebugLevel.WARNING),
    ERROR("ERROR", 31, DebugLevel.ERROR),
    CRITICAL("CRITICAL", 41, DebugLevel.ERROR),
    BUFFER("BUFFER", 36, DebugLevel.NONE);

    private final String label;
    private final int colour; // An ANSI colour code.
    private final DebugLevel first;

    /**
     * @param label The word between the brackets.
     * @param colour Its ANSI colour code.
     * @param first The quietest level that shows it.
     */

    LogType(String label, int colour, DebugLevel first) {
        this.label = label;
        this.colour = colour;
        this.first = first;
    }

    /**
     * @param level The active level.
     * @return Whether that level shows this line.
     */

    boolean isShown(DebugLevel level) {
        return level.compareTo(first) >= 0;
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
