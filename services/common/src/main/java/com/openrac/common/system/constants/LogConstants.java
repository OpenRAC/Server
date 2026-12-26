package com.openrac.common.system.constants;

import com.openrac.common.system.Environment;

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
    public static final int WINDOWS_OUTPUT = -11; // STD_OUTPUT_HANDLE of the Windows console.
    public static final int WINDOWS_ANSI_MODE = 4; // ENABLE_VIRTUAL_TERMINAL_PROCESSING of the Windows console.
    public static final String TERMINAL = System.getenv("TERM"); // Null in a plain Windows console.

    // The timestamp that opens each line, shared by every thread.
    public static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss").withZone(ZoneId.systemDefault());

    /**
     * @return The level's name, from the environment files once they are loaded.
     */

    public static String getLevel() {
        return Environment.getString("DEBUG_LEVEL", DEBUG_LEVEL);
    }

    /**
     * @return Whether debug lines print, from the environment files once they are loaded.
     */

    public static boolean isDebugging() {
        return Environment.getBoolean("DEBUGGING", DEBUGGING);
    }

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
