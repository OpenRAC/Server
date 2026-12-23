package com.openrac.common.utils.logger;

/**
 * Verbosity levels for the logging system, from no output (NONE) to full output (ALL).
 * Each level also shows what the levels before it do.
 */

public enum DebugLevel {
    NONE,
    ERROR,
    WARNING,
    INFO,
    VERBOSE,
    ALL
}
