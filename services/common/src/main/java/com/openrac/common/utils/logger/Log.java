package com.openrac.common.utils.logger;

import com.openrac.common.system.constants.LogConstants;

import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.Locale;

/**
 * Centralized logging utility that outputs coloured, level-filtered messages to the console. The
 * level comes from the DEBUG_LEVEL environment variable and the debug gate from DEBUGGING.
 */

public class Log {
    private static volatile DebugLevel level = toLevel(LogConstants.DEBUG_LEVEL);
    private static volatile boolean debugging = LogConstants.DEBUGGING;

    /**
     * Outputs an info message to the console if the current debug level is set to show info messages.
     * @param message The message to output.
     */

    public static void info(String message) {
        log(LogType.INFO, message);
    }

    /**
     * Outputs a debug message to the console if the current debug level is set to show debug messages.
     * @param message The message to output.
     */

    public static void debug(String message) {
        // Debug messages only print with debugging mode enabled.
        if (debugging) log(LogType.DEBUG, message);
    }

    /**
     * Outputs a debug error message to the console if the current debug level is set to show debug errors.
     * @param message The message to output.
     */

    public static void debugError(String message) {
        // Skip if we are not in debugging mode.
        if (debugging) log(LogType.DEBUG_ERROR, message);
    }

    /**
     * Outputs a verbose message to the console. Only emitted when the debug level is
     * explicitly {@code VERBOSE} or {@code ALL}, gated tighter than {@link #info(String)}
     * so per-packet tracing doesn't drown the default log stream.
     * @param message The message to output.
     */

    public static void verbose(String message) {
        // Skip unless the operator explicitly opted in to verbose output.
        if (debugging) log(LogType.VERBOSE, message);
    }

    /**
     * Outputs a notice message to the console if the current debug level is set to show notices.
     * @param message The message to output.
     */

    public static void notice(String message) {
        log(LogType.NOTICE, message);
    }

    /**
     * Outputs a warning message to the console if the current debug level is set to show warnings.
     * @param message The message to output.
     */

    public static void warning(String message) {
        log(LogType.WARNING, message);
    }

    /**
     * Outputs an error message to the console if the current debug level is set to show errors.
     * @param message The message to output.
     */

    public static void error(String message) {
        log(LogType.ERROR, message);
    }

    /**
     * Outputs a critical message to the console if the current debug level is set to show critical messages.
     * @param message The message to output.
     */

    public static void critical(String message) {
        log(LogType.CRITICAL, message);
    }

    /**
     * Helper function for logging binary data to the console.
     * @param buffer The buffer to log.
     */

    public static void buffer(ByteBuffer buffer) {
        StringBuilder builder = new StringBuilder();

        for (int i = 0; i < buffer.limit(); i++) builder.append(buffer.get(i)).append(" ");

        log(LogType.BUFFER, builder.toString());
    }

    /**
     * Shortcut for logging a raw byte array.
     * @param bytes The bytes to log.
     */

    public static void buffer(byte[] bytes) {
        buffer(ByteBuffer.wrap(bytes));
    }

    /**
     * Outputs a message to the console based on the level and colour. All logs are routed
     * through this method. Format generally follows the pattern:
     * DATE (PURPLE), [LEVEL (COLOUR)], MESSAGE (WHITE)
     * @param type The kind of line.
     * @param message The message to output.
     */

    private static void log(LogType type, String message) {
        // Each level shows its own kinds of line.
        if (!type.isShown(level)) return;

        String time = LogConstants.TIME_FORMAT.format(Instant.ofEpochMilli(System.currentTimeMillis()));

        System.out.println(colour(time, LogConstants.TIME_COLOUR) + " [" + colour(type.getLabel(), type.getColour()) + "] " + message);
    }

    /**
     * @param text The text to colour.
     * @param colour An ANSI colour code.
     * @return The text between the colour and the default one, or alone where colours do not work.
     */

    private static String colour(String text, int colour) {
        // Some Windows consoles would print the codes.
        if (!ConsoleColours.enabled) return text;

        return "\u001B[" + colour + "m" + text + "\u001B[0m";
    }

    /**
     * Takes the level and the debug gate from the environment files, once they are loaded.
     */

    public static void applySettings() {
        setLevel(toLevel(LogConstants.getLevel()));
        setDebugging(LogConstants.isDebugging());
    }

    /**
     * Converts a level's name, as DEBUG_LEVEL spells it, to an enum.
     * @param name The level's name.
     * @return The debug level as an object of the DebugLevel enum.
     */

    public static DebugLevel toLevel(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "none" -> DebugLevel.NONE;
            case "error" -> DebugLevel.ERROR;
            case "warning", "warn" -> DebugLevel.WARNING;
            case "info" -> DebugLevel.INFO;
            case "verbose" -> DebugLevel.VERBOSE;

            // By default, we always want to show all logs.
            default -> DebugLevel.ALL;
        };
    }

    /**
     * Returns the active debug level.
     * @return The current level.
     */

    public static DebugLevel getLevel() {
        return level;
    }

    /**
     * Whether {@link #verbose(String)} prints anything, so a hot path can skip building a line nobody
     * will see. It needs debugging mode and a level of {@code VERBOSE} or {@code ALL}.
     * @return Whether verbose lines are printed.
     */

    public static boolean isVerbose() {
        return debugging && LogType.VERBOSE.isShown(level);
    }

    /**
     * Overrides the active debug level (otherwise derived from the DEBUG_LEVEL environment variable).
     * @param debugLevel The level to set.
     */

    public static void setLevel(DebugLevel debugLevel) {
        level = debugLevel;
    }

    /**
     * Overrides the debugging gate that controls whether {@link #debug(String)} emits output
     * (otherwise derived from the DEBUGGING environment variable).
     * @param value Whether debug messages should be emitted.
     */

    public static void setDebugging(boolean value) {
        debugging = value;
    }
}
