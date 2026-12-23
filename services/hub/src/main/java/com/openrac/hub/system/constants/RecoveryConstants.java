package com.openrac.hub.system.constants;

/**
 * How a player gets back in without the paper key: a password backup, or friends who vouch.
 */

public class RecoveryConstants {
    public static final String REQUEST_DOMAIN = "openrac-recovery-v1"; // Opens a new device's request.
    public static final String FINISH_DOMAIN = "openrac-finish-v1"; // Opens its claim after the wait.

    public static final int KEY_LENGTH = 64; // Hex digits of a key.
    public static final int APPROVAL_LENGTH = KEY_LENGTH + 128; // A friend's key and its signature.
    public static final int REQUEST_SECONDS = 86_400; // The longest a request may stay valid.
    public static final int TRUSTEES = 5;
    public static final int QUORUM = 3; // Trustees that must approve.
    public static final long MIN_FRIEND_SECONDS = 30L * 86_400; // Younger friendships cannot vouch.

    // Public recovery key, fixed Argon2id parameters, salt, nonce and sealed seed.
    public static final String BACKUP_PATTERN = "[0-9a-f]{64},argon2id,19,65536,3,4,[0-9a-f]{32},[0-9a-f]{48},[0-9a-f]{96}";
}
