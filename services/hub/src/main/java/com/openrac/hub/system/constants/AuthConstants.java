package com.openrac.hub.system.constants;

import com.openrac.common.system.Environment;

/**
 * Passwords and sessions of the game's own login screen.
 */

public class AuthConstants {
    public static final int MIN_PASSWORD_LENGTH = Environment.getInt("MIN_PASSWORD_LENGTH", 4);
    public static final int MAX_PASSWORD_LENGTH = 32; // Well under the hash's 72 byte limit.

    // Wrong passwords one address may send before it waits out the window.
    public static final int LOGIN_FAILURES = Environment.getInt("LOGIN_FAILURES", 10);
    public static final int LOGIN_WINDOW_SECONDS = Environment.getInt("LOGIN_WINDOW_SECONDS", 600);

    public static final int SESSION_DAYS = Environment.getInt("SESSION_DAYS", 30); // A login's token lasts this long.
    public static final int TOKEN_BYTES = 32;
}
