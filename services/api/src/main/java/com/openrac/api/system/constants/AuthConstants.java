package com.openrac.api.system.constants;

import java.time.Duration;

/**
 * How operators sign in, and how long they stay signed in.
 */

public final class AuthConstants {
    public static final long SESSION_LIFETIME = Duration.ofHours(12).toMillis();
    public static final long SESSION_IDLE = Duration.ofMinutes(30).toMillis(); // An open event stream does not count as use.
    public static final int TOKEN_BYTES = 32;
    public static final String BEARER_PREFIX = "Bearer ";
    public static final String BEARER_PATTERN = "Bearer [A-Za-z0-9_-]{43}";

    // The first step: a password earns a short challenge.
    public static final int MAX_PASSWORD_BYTES = 72; // Bcrypt ignores everything past this.
    public static final int MAX_CHALLENGES = 2048;
    public static final int MAX_CHALLENGE_LENGTH = 64;
    public static final long CHALLENGE_LIFETIME = Duration.ofMinutes(5).toMillis();

    // The second step: a code from an authenticator, or a recovery code.
    public static final int SEED_BYTES = 20;
    public static final long CODE_STEP = Duration.ofSeconds(30).toMillis();
    public static final int CODE_DRIFT = 1; // Steps a phone's clock may be off, either way.
    public static final int MAX_CODE_LENGTH = 32;
    public static final int RECOVERY_CODES = 10;
    public static final int RECOVERY_CODE_BYTES = 16;
    public static final String RECOVERY_CODE_PATTERN = "[A-Z2-7]{26}";

    // How seeds and typed secrets are encoded.
    public static final int SEAL_NONCE_BYTES = 12;
    public static final int SEAL_TAG_BITS = 128;
    public static final int BASE32_BITS = 5; // Bits each typed character carries.
    public static final int CODE_RANGE = 1_000_000; // Six digits.

    // Throttling, per address and per account.
    public static final long ATTEMPT_WINDOW = Duration.ofMinutes(10).toMillis();
    public static final int MAX_WINDOWS = 20_000; // Kept per table, the oldest makes room.
    public static final int MAX_ADDRESS_REQUESTS = 100;
    public static final int MAX_ACCOUNT_REQUESTS = 40;
    public static final int MAX_SESSION_REQUESTS = 1200;
    public static final int MAX_ADDRESS_FAILURES = 30;
    public static final int MAX_ACCOUNT_FAILURES = 5;

    public static final int QUEUED_HASHES = 4; // Callers that may wait for a hashing thread.
}
