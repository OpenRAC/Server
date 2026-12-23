package com.openrac.server.system.constants;

import com.openrac.common.system.constants.CapabilityConstants;

/**
 * The ban list publisher: its key files and its connection to the hub.
 */

public final class PublisherConstants {
    public static final String PRIVATE_KEY_FILE = "issuer.pk8";
    public static final String PUBLIC_KEY_FILE = "issuer.pub";
    public static final String FOLDER_PERMISSIONS = "rwx------";

    public static final int TIMEOUT_MS = 5000; // To connect, and for each answer.
    public static final int MAX_FRAME_BYTES = 8192;
    public static final int MAX_REPLY_BYTES = 8188; // A frame less its type, opcode and length.
    public static final String REASON_PATTERN = "[ -~]{1,128}"; // Printable ASCII.

    // The hub's greeting, then its UDP offer with the feature byte.
    public static final int GREETING_BYTES = 5;
    public static final int FEATURES_OFFSET = 13;
    public static final int KEY_HUB_FEATURES = CapabilityConstants.FEATURE_SERVERS | CapabilityConstants.FEATURE_KEYS;
}
