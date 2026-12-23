package com.openrac.common.system.constants;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * Constants for the logger. The logger starts before the environment files load, so its settings
 * come from the process: an environment variable, else a system property.
 */

public class LogConstants {
    public static final String DEBUG_LEVEL = getSetting("DEBUG_LEVEL", "all");
    public static final boolean DEBUGGING = Boolean.parseBoolean(getSetting("DEBUGGING", "false"));

    public static final int TIME_COLOUR = 35; // The timestamp's ANSI colour code.

    // The timestamp that opens each line, shared by every thread.
    public static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss").withZone(ZoneId.systemDefault());

    /**
     * @param key The setting to read.
     * @param defaultValue The value when neither place sets it.
     * @return The setting's value.
     */

    private static String getSetting(String key, String defaultValue) {
        String value = System.getenv(key);

        // An environment variable outranks a system property.
        if (value == null) value = System.getProperty(key);

        return value == null ? defaultValue : value;
    }
}
