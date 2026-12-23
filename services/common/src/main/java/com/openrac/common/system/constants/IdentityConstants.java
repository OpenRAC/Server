package com.openrac.common.system.constants;

import com.openrac.common.system.Environment;

/**
 * Signing keys and the signed login, as launchers and services write them.
 */

public class IdentityConstants {
    public static final String IDENTITY_KEY = Environment.getString("IDENTITY_KEY", ""); // Empty: each listener signs with its own key.

    public static final String ALGORITHM = "Ed25519";
    public static final String KEY_PREFIX = "302a300506032b6570032100"; // SubjectPublicKeyInfo ahead of the raw key.
    public static final int KEY_BYTES = 32; // A raw public key.
    public static final int SIGNATURE_LENGTH = 128; // Hex digits of a signature.

    public static final String CHALLENGE_DOMAIN = "openrac-challenge-v1:"; // Opens every challenge a service signs.
    public static final String LOGIN_DOMAIN = "openrac-login-v1:"; // Opens every login a player signs.
    public static final int NONCE_BYTES = 32;
    public static final int CHALLENGE_SECONDS = 60; // How long a challenge may wait for its answer.
    public static final int MAX_ANSWER_LENGTH = 8192; // Characters of a signed answer.
    public static final int ANSWER_FIELDS = 6;

    public static final String WEB_NETWORK_DOMAIN = "openrac-web-network-v1:"; // Opens the network digest of a website sign-in.
}
