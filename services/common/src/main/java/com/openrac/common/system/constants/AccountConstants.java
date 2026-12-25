package com.openrac.common.system.constants;

import com.openrac.common.system.Environment;

import java.time.Duration;

/**
 * Account rules the hub enforces and the website shows.
 */

public final class AccountConstants {
    public static final int MAX_ACCOUNT_NAME_LENGTH = 16; // What the game's login screen takes.
    public static final int FIRST_PRINTABLE = 0x20; // The ASCII range a name may use.
    public static final int LAST_PRINTABLE = 0x7E;
    public static final int PASSWORD_COST = Environment.getInt("PASSWORD_COST", 10); // Hash rounds, as a power of two.

    public static final Duration NAME_RESERVATION = Duration.ofDays(30); // An idle name without a key is released after this.
    public static final int RESERVATION_PAGE = 32; // Credentials checked in one idle-name pass.
    public static final int TAG_LENGTH = 4; // Leading characters of a player key shown beside its name.
    public static final String UNNAMED_PREFIX = "Player #"; // An account without a name, before its tag.

    // How many account and stats requests one connection may make.
    public static final int ACCOUNT_REQUEST_BURST = Environment.getInt("HUB_ACCOUNT_REQUEST_BURST", 40); // The game's stats burst after login.
    public static final int ACCOUNT_REQUEST_PER_SECOND = Environment.getInt("HUB_ACCOUNT_REQUEST_PER_SECOND", 10); // Ladder screens page quickly.

    /** Holds values only. */

    private AccountConstants() {}
}
