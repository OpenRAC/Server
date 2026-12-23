package com.openrac.api.system.constants;

import com.openrac.common.system.Environment;

import java.time.Duration;

/**
 * Website sign-in: lifetimes, throttles and the size of every secret.
 */

public final class WebAuthConstants {
    public static final String ORIGIN = Environment.getString("WEB_ORIGIN", "http://localhost:3000"); // The only accepted browser origin.

    public static final long SESSION_LIFETIME = Duration.ofDays(30).toMillis();
    public static final long CONFIRMATION_WINDOW = Duration.ofMinutes(5).toMillis(); // A launcher sign-in confirms changes this long.

    public static final int WORK_BITS = 16; // Leading zero bits of a solved registration puzzle.
    public static final int WORK_ZEROS = WORK_BITS / 4; // The same, as hex digits.
    public static final int MAX_WORK_LENGTH = 12;
    public static final int MAX_WORK_TICKETS = 16_384;
    public static final long WORK_LIFETIME = Duration.ofMinutes(5).toMillis();

    public static final int MAX_SECRET_LENGTH = 64; // Challenges and recovery codes.
    public static final int SESSION_ID_LENGTH = 36;
    public static final int MIN_PASSWORD_LENGTH = 10;

    public static final int RECOVERY_CODES = 10;
    public static final int RECOVERY_CODE_BYTES = 16;
    public static final int LAUNCHER_CODE_BYTES = 5;
    public static final long LAUNCHER_CODE_LIFETIME = Duration.ofMinutes(2).toMillis();

    public static final int MAX_WINDOWS = 20_000; // Throttle windows kept per table.
    public static final long ATTEMPT_WINDOW = Duration.ofMinutes(10).toMillis();
    public static final long REGISTRATION_WINDOW = Duration.ofDays(1).toMillis();
    public static final int MAX_REGISTRATIONS = 5; // Per address and day.
    public static final int MAX_NAME_CHECKS = 300;
    public static final int MAX_REGISTRATION_ATTEMPTS = 8;
    public static final int MAX_LAUNCHER_STARTS = 40;
    public static final int MAX_LAUNCHER_POLLS = 1200;
    public static final int MAX_PAIR_FAILURES = 10; // One name from one address.
    public static final int MAX_NAME_FAILURES = 100;
    public static final int MAX_ADDRESS_FAILURES = 40;

    /** Holds values only. */

    private WebAuthConstants() {}
}
